package org.aetherlinux.desktop

import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.rootfs.GuestFiles
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.linux.AppCatalog
import org.aetherlinux.runtime.linux.CatalogApp
import org.aetherlinux.runtime.linux.DesktopEntries
import org.aetherlinux.runtime.linux.PacmanProgress
import org.aetherlinux.storage.AppPaths

/**
 * Anwendungsverwaltung (ADR-047): installiert und entfernt Katalog-Anwendungen mit pacman
 * (als root im Gast, nur auf Nutzerwunsch), zeigt Fortschritt und Protokoll und liest die
 * installierten Anwendungen aus den `.desktop`-Dateien. Höchstens ein pacman-Auftrag je Instanz.
 */
class AppManager(
    private val linux: LinuxManager,
    private val paths: AppPaths,
    private val scope: CoroutineScope,
) {
    enum class Action(val title: String) { INSTALL("Installation"), REMOVE("Deinstallation") }

    data class Job(
        val instanceId: String,
        val appId: String,
        val action: Action,
        val phase: String = "Startet",
        val fraction: Float? = null,
        val log: List<String> = emptyList(),
        val running: Boolean = true,
        /** Null bei Erfolg oder solange der Auftrag läuft. */
        val error: String? = null,
    )

    private val _jobs = MutableStateFlow<Map<String, Job>>(emptyMap())
    /** Letzter Auftrag je Instanz (läuft oder beendet). */
    val jobs: StateFlow<Map<String, Job>> = _jobs.asStateFlow()

    /** Verfügbarkeit (aarch64-Paket in den Paketquellen) und Installationsstand der Katalog-Pakete. */
    suspend fun status(instanceId: String): AppCatalog.Status {
        val r = linux.environment(instanceId).run(GuestCommand.script(AppCatalog.statusScript(), GuestUser.ROOT), 2.minutes)
        if (r.launchError != null) throw IllegalStateException(r.launchError)
        return AppCatalog.parseStatus(r.stdout)
    }

    /** Installierte grafische Anwendungen laut `.desktop`-Dateien des Gastes. */
    suspend fun entries(instanceId: String, user: GuestUser): List<DesktopEntries.Entry> = withContext(Dispatchers.IO) {
        DesktopEntries.list(GuestFiles(paths.rootfsDir(instanceId)), user.home)
    }

    fun install(instanceId: String, app: CatalogApp) = run(instanceId, app, Action.INSTALL, AppCatalog.installScript(app))

    fun remove(instanceId: String, app: CatalogApp) = run(instanceId, app, Action.REMOVE, AppCatalog.removeScript(app))

    fun logFile(instanceId: String, appId: String) = File(File(paths.instanceDir(instanceId), "app-logs"), "$appId.log")

    private fun run(instanceId: String, app: CatalogApp, action: Action, script: String): Boolean {
        if (_jobs.value[instanceId]?.running == true || linux.isBusy(instanceId)) return false
        _jobs.update { it + (instanceId to Job(instanceId, app.id, action)) }
        scope.launch(Dispatchers.IO) {
            val log = ArrayList<String>()
            val progress = PacmanProgress()
            fun update(transform: (Job) -> Job) = _jobs.update { m -> m[instanceId]?.let { m + (instanceId to transform(it)) } ?: m }
            var exit: Int? = null
            var error: String? = null
            try {
                linux.environment(instanceId).stream(GuestCommand.script(script, GuestUser.ROOT), 2.hours).collect { e ->
                    val line = when (e) {
                        is ProcessEvent.Stdout -> e.line
                        is ProcessEvent.Stderr -> e.line
                        is ProcessEvent.Finished -> {
                            exit = e.result.exitCode
                            e.result.launchError?.let { error = "Start fehlgeschlagen: $it" }
                            null
                        }
                        else -> null
                    } ?: return@collect
                    log += line
                    if (log.size > MAX_LOG) log.removeAt(0)
                    val step = progress.parse(line)
                    update { j -> j.copy(log = log.toList(), phase = step?.phase ?: j.phase, fraction = if (step != null) step.fraction else j.fraction) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
            val failure = error ?: exit?.takeIf { it != 0 }?.let { code ->
                // Letzte Fehlermeldung von pacman als Grund (z. B. „target not found“, „could not satisfy dependencies“).
                (log.lastOrNull { it.startsWith("error:") } ?: "pacman beendet mit Code $code")
            }
            runCatching {
                logFile(instanceId, app.id).apply { parentFile?.mkdirs() }.writeText(
                    "${action.title} ${app.title} (${app.packages.joinToString(" ")}): ${failure ?: "erfolgreich"}\n" + log.joinToString("\n") + "\n",
                )
            }
            update { j -> j.copy(running = false, error = failure, phase = if (failure == null) "Fertig" else "Fehlgeschlagen", fraction = if (failure == null) 1f else j.fraction) }
        }
        return true
    }

    private companion object {
        const val MAX_LOG = 500
    }
}
