package org.aetherlinux.diagnostics

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.aetherlinux.BuildConfig
import org.aetherlinux.compat.CompatibilityChecker
import org.aetherlinux.desktop.DesktopManager
import org.aetherlinux.diagnostics.DiagnosticsReport.Section
import org.aetherlinux.diagnostics.DiagnosticsReport.bytes
import org.aetherlinux.diagnostics.DiagnosticsReport.tail
import org.aetherlinux.instance.InstanceRepository
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.storage.AppPaths
import org.aetherlinux.storage.StorageInfo
import java.util.concurrent.TimeUnit

/**
 * Sammelt den Diagnosebericht auf Nutzeraktion. Enthält Geräte- und App-Daten, die
 * Kompatibilitätsprüfung, Installationsstand und -protokolle, Desktop-Protokolle, die
 * Desktop-Diagnose mit Starttest grafischer Programme (nur bei laufender Sitzung),
 * Absturzberichte und das Android-Log der App.
 *
 * Bewusst **nicht** enthalten: Instanz-Konfiguration (Umgebungsvariablen, Autostart-Skript
 * können Zugangsdaten enthalten), Dateiinhalte der Gäste, Seriennummern und Konten.
 * Werte hinter `password=`, `token:` usw. werden geschwärzt ([DiagnosticsReport.redact]).
 */
class DiagnosticsCollector(
    private val context: Context,
    private val paths: AppPaths,
    private val storage: StorageInfo,
    private val instances: InstanceRepository,
    private val linux: LinuxManager,
    private val compat: CompatibilityChecker,
    private val crashes: CrashLog,
    private val desktop: DesktopManager,
    private val host: org.aetherlinux.ui.HostStats,
) {
    suspend fun collect(nowMillis: Long = System.currentTimeMillis()): String = withContext(Dispatchers.IO) {
        val sections = buildList {
            add(Section("App und Gerät", device()))
            add(section("Kompatibilitätsprüfung") { compatibility() })
            add(section("Instanzen") { instances() })
            add(section("Ressourcen, Prozesse und Beendigungen") { resources() })
            add(section("Desktop-Diagnose (laufende Sitzung)") { desktop.diagnose() })
            add(section("GPU (Geräteanalyse, VirGL-Server)") { desktop.gpuDiagnostics() })
            add(Section("Absturzberichte", crashReports()))
            add(Section("Fehler aus Hintergrundaufgaben (errors.log)", crashes.errors().lines().filter { it.isNotEmpty() }.takeLast(400)))
            add(section("Android-Log der App (logcat, nur eigener Prozess)") { logcat() })
        }
        DiagnosticsReport.render(
            header = listOf(
                "Aether Linux – Diagnosebericht",
                "Erstellt: ${CrashLog.timestamp(nowMillis)}",
                "Dieser Bericht wurde nur lokal erzeugt. Bitte vor dem Teilen durchsehen.",
            ),
            sections = sections,
        )
    }

    /** Ein fehlschlagender Abschnitt bricht den Bericht nicht ab. */
    private suspend fun section(title: String, block: suspend () -> List<String>): Section =
        try {
            Section(title, block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Section(title, listOf("(Fehler beim Sammeln: ${e.javaClass.simpleName}: ${e.message})"))
        }

    private fun device(): List<String> {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(it) }
        val power = context.getSystemService(PowerManager::class.java)
        val free = runCatching { storage.stats(paths.filesDir) }.getOrNull()
        val notifications = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return listOf(
            "App: ${BuildConfig.APPLICATION_ID} ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), ${if (BuildConfig.DEBUG) "Debug" else "Release"}",
            "Gerät: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}, ${Build.PRODUCT})",
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), Sicherheitspatch ${Build.VERSION.SECURITY_PATCH}",
            "Build: ${Build.DISPLAY}",
            "Kernel: ${System.getProperty("os.version")}",
            "ABIs: ${Build.SUPPORTED_ABIS.joinToString()}",
            "RAM: gesamt ${bytes(memory.totalMem)}, verfügbar ${bytes(memory.availMem)}, knapp: ${memory.lowMemory}",
            "App-Speicher frei: ${bytes(free?.availableBytes)} von ${bytes(free?.totalBytes)}",
            "Akkuoptimierung ignoriert: ${power?.isIgnoringBatteryOptimizations(context.packageName)}",
            "Benachrichtigungen erlaubt: $notifications",
            "nativeLibraryDir: ${paths.nativeLibraryDir.list()?.sorted()?.joinToString().orEmpty()}",
        )
    }

    /** Messwerte wie in der Übersicht (ADR-046) plus Prozessliste je Instanz; nur Name, kein Befehl. */
    private fun resources(): List<String> {
        val r = host.resources()
        val scanner = org.aetherlinux.runtime.process.InstanceProcesses(selfPid = android.os.Process.myPid(), signal = { _, _ -> })
        return buildList {
            add("Swap (gesamtes Gerät): belegt ${bytes(r.swapUsedBytes)} von ${bytes(r.swapTotalBytes)}")
            add("App-Prozess PSS: ${bytes(r.appPssBytes)}; Prozesse der App-UID: ${r.uidProcesses ?: "nicht lesbar"}")
            add("RLIMIT_NPROC: ${r.nprocLimit ?: "nicht lesbar"}; oom_score_adj: ${r.oomScoreAdj ?: "nicht lesbar"}")
            add("Phantom-Prozess-Limit: Android-Standard 32 (nicht vom Gerät gelesen)")
            add("Android-Exit-Gründe des App-Prozesses:")
            addAll(host.exitReasons().ifEmpty { listOf("(keine oder nicht verfügbar)") }.map { "  $it" })
            add("Desktop-Ereignisse:")
            addAll(desktop.events.value.ifEmpty { listOf("(keine)") }.map { "  $it" })
            instances.instances.value.forEach { instance ->
                val usage = runCatching { scanner.scan(paths.rootfsDir(instance.id)) }.getOrNull() ?: return@forEach
                if (!usage.isRunning) return@forEach
                add("--- Prozesse ${instance.id}: ${usage.count} (+ Tracer), ${bytes(usage.memoryBytes)}")
                usage.processes.forEach { p ->
                    add("  ${p.pid} ${p.parentPid} ${if (p.isTracer) "proot" else p.role.title} ${p.name} ${bytes(p.memoryBytes)}${if (p.memoryIsPss) "" else " (RSS)"}")
                }
            }
        }
    }

    private suspend fun compatibility(): List<String> {
        val report = withTimeoutOrNull(60_000) { compat.check() } ?: return listOf("(Zeitüberschreitung nach 60 s)")
        return listOf("Gesamt: ${report.overall}", "Fakten: ${report.facts}") +
            report.checks.map { "[${it.status}] ${it.id}: ${it.summary}" + (it.advice?.let { a -> " – $a" } ?: "") }
    }

    private suspend fun instances(): List<String> {
        instances.load()
        val list = instances.instances.value
        if (list.isEmpty()) return listOf("(keine Instanz)")
        return list.flatMap { instance ->
            val record = runCatching { linux.setupStore(instance.id).load() }.getOrNull()
            buildList {
                add("--- ${instance.name} (${instance.id})")
                add("Quelle: ${instance.sourceId}, Zustand: ${instance.state}, Standardbenutzer: ${instance.defaultUser ?: "root"}")
                instance.lastError?.let { add("Letzter Fehler: $it") }
                if (record == null) {
                    add("Installationsstand: keiner")
                } else {
                    add(
                        "Installation: ${record.status}, Profil ${record.profile}, Stufe ${record.currentStage}, " +
                            "fertig ${record.completedStages.joinToString()}, Versuche ${record.attempts}",
                    )
                    if (record.failedStage != null || record.error != null) {
                        add("Fehlgeschlagen: ${record.failedStage} / ${record.failedStep}: ${record.error}")
                    }
                    record.verification.forEach { add("Prüfung ${if (it.passed) "ok" else "FEHLER"} ${it.id}: ${it.output.take(300)}") }
                }
                add("setup.log (Ende):")
                addAll(tail(linux.setupStore(instance.id).logFile, 150).map { "  $it" })
                val display = paths.displayDir(instance.id)
                listOf("session.log", "xvnc.log").forEach { name ->
                    add("$name (Ende):")
                    addAll(tail(java.io.File(display, name), 80).map { "  $it" })
                }
            }
        }
    }

    private fun crashReports(): List<String> {
        val reports = crashes.reports()
        if (reports.isEmpty()) return listOf("(keine)")
        return reports.flatMap { listOf("--- ${it.name}") + tail(it, 120) }
    }

    /**
     * Seit Android 4.1 sieht eine App mit `logcat -d` nur die Einträge ihrer eigenen UID;
     * ein Zugriff auf fremde Logs ist damit weder möglich noch gewollt.
     */
    private fun logcat(): List<String> {
        val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", "1500")
            .redirectErrorStream(true)
            .start()
        val lines = process.inputStream.bufferedReader().use { it.readLines() }
        if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroy()
        return lines
    }
}
