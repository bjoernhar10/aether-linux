package org.aetherlinux.desktop

import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.aetherlinux.engine.desktop.DesktopCheck
import org.aetherlinux.engine.desktop.DesktopOptions
import org.aetherlinux.engine.desktop.DesktopSession
import org.aetherlinux.engine.desktop.DesktopState
import org.aetherlinux.engine.desktop.DisplayMode
import org.aetherlinux.linux.ForegroundRequests
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.rootfs.DesktopSupport
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.linux.PackageProfiles
import org.aetherlinux.runtime.proot.Binding
import org.aetherlinux.storage.AppPaths

/**
 * Verwaltet die (höchstens eine) grafische Desktop-Sitzung der App (ADR-030).
 * Die Sitzung gehört zum Anwendungsprozess, nicht zum Bildschirm: Der
 * Desktop-Viewer kann sich trennen und neu verbinden, ohne dass Linux-
 * Anwendungen beendet werden. Solange die Sitzung läuft, hält ein Foreground
 * Service den Prozess am Leben; [stop] beendet alle Prozesse der Sitzung.
 */
class DesktopManager(
    private val linux: LinuxManager,
    private val paths: AppPaths,
    private val foreground: ForegroundRequests,
    private val scope: CoroutineScope,
) {
    /** Laufende oder zuletzt gestartete Sitzung. */
    data class Active(
        val instanceId: String,
        val user: GuestUser,
        val session: DesktopSession,
        val options: DesktopOptions,
    )

    private val _active = MutableStateFlow<Active?>(null)
    val active: StateFlow<Active?> = _active.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<DesktopState> = _active
        .flatMapLatest { it?.session?.state ?: flowOf(DesktopState.Stopped) }
        .stateIn(scope, SharingStarted.Eagerly, DesktopState.Stopped)

    private val lock = Mutex()
    private var audio: AudioBridge? = null

    init {
        // Foreground Service genau so lange, wie eine Sitzung startet oder läuft.
        scope.launch {
            state.collect { s ->
                when (s) {
                    DesktopState.Starting, is DesktopState.Running, DesktopState.Stopping -> foreground.acquire(FOREGROUND_KEY)
                    DesktopState.Stopped, is DesktopState.Failed -> foreground.release(FOREGROUND_KEY)
                }
                val active = _active.value
                if (s is DesktopState.Running && active != null && active.options.audio) {
                    if (audio == null) audio = AudioBridge(active.session.audioFifo).also { it.start() }
                } else if (s !is DesktopState.Running) {
                    audio?.stop()
                    audio = null
                }
            }
        }
    }

    /** Prüft im Gast, ob die Desktop-Pakete installiert sind (null = Prüfung nicht möglich). */
    suspend fun check(instanceId: String): DesktopCheck? {
        val result = linux.environment(instanceId).run(GuestCommand.script("${DesktopSupport.GUEST_COMMAND} check"), 2.minutes)
        return DesktopCheck.parse(result.stdout)
    }

    /**
     * Desktop-Diagnose im Gast (`aether-desktop diagnose`) gegen die laufende Sitzung: Umgebung,
     * Prozesse, Sockets, Qt-Plugins, fehlende Bibliotheken, Sitzungsprotokoll und ein Starttest
     * (xterm, Konsole, Dolphin, Kate, qtdiag6). Läuft wie ein Terminal-Tab in einem eigenen
     * PRoot-Prozessbaum, mit dem Display-Verzeichnis eingebunden.
     */
    suspend fun diagnose(): List<String> {
        val active = _active.value
        if (active == null || active.session.state.value !is DesktopState.Running) {
            return listOf("Keine laufende Desktop-Sitzung – für den Starttest grafischer Programme zuerst den Desktop starten.")
        }
        val command = GuestCommand(
            listOf(DesktopSupport.GUEST_COMMAND, "diagnose"),
            active.user,
            environment = mapOf("AETHER_DISPLAY_DIR" to DesktopSupport.GUEST_DISPLAY_DIR),
        )
        val bindings = listOf(Binding(paths.displayDir(active.instanceId).path, DesktopSupport.GUEST_DISPLAY_DIR))
        val result = linux.environment(active.instanceId).run(command, DIAGNOSE_TIMEOUT, bindings)
        return buildList {
            add("Instanz ${active.instanceId}, Benutzer ${active.user.name}, Exit ${result.exitCode}" + if (result.timedOut) " (Zeitüberschreitung)" else "")
            result.launchError?.let { add("Start fehlgeschlagen: $it") }
            addAll(result.stdout)
            if (result.stderr.isNotEmpty()) add("-- stderr:")
            addAll(result.stderr.takeLast(100))
        }
    }

    /** Installationsskript (pacman) für die Desktop-Pakete, optional mit Audio-Brücke. */
    fun installScript(audio: Boolean): String =
        PackageProfiles.installScript(PackageProfiles.DESKTOP.packages + if (audio) PackageProfiles.DESKTOP_AUDIO.packages else emptyList())

    fun start(instanceId: String, user: GuestUser, mode: DisplayMode, options: DesktopOptions) {
        if (linux.isLocked(instanceId)) return
        scope.launch {
            lock.withLock {
                val current = _active.value
                if (current != null) {
                    val running = current.session.state.value
                    if (current.instanceId == instanceId && (running is DesktopState.Running || running == DesktopState.Starting)) return@withLock
                    current.session.stop()
                }
                val session = DesktopSession(linux.environment(instanceId), paths.displayDir(instanceId), user, scope)
                _active.value = Active(instanceId, user, session, options)
                session.start(mode, options)
            }
        }
    }

    fun stop() {
        scope.launch { lock.withLock { _active.value?.session?.stop() } }
    }

    /** Beendet die Sitzung und wartet, bis ihre Prozesse beendet sind (Instanz stoppen, Sicherung). */
    suspend fun stopNow() {
        lock.withLock { _active.value?.session?.stop() }
    }

    fun restart(mode: DisplayMode) {
        scope.launch {
            lock.withLock {
                val active = _active.value ?: return@withLock
                active.session.restart(mode, active.options)
            }
        }
    }

    private companion object {
        const val FOREGROUND_KEY = "desktop"

        /** Fünf Programme zu je höchstens 45 s plus Prüfungen. */
        val DIAGNOSE_TIMEOUT = 6.minutes
    }
}
