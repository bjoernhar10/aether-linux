package org.aetherlinux.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.withContext
import org.aetherlinux.engine.desktop.DesktopCheck
import org.aetherlinux.engine.desktop.DesktopOptions
import org.aetherlinux.engine.desktop.DesktopSession
import org.aetherlinux.engine.desktop.DesktopState
import org.aetherlinux.engine.desktop.DisplayMode
import org.aetherlinux.engine.desktop.RenderBackend
import org.aetherlinux.linux.ForegroundRequests
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.rootfs.DesktopSupport
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.gpu.GlSelfTest
import org.aetherlinux.runtime.gpu.GpuInfoRunner
import org.aetherlinux.runtime.gpu.GpuReport
import org.aetherlinux.runtime.gpu.VirglServer
import org.aetherlinux.runtime.linux.PackageProfiles
import org.aetherlinux.runtime.process.InstanceProcesses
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
    private val gpuInfo: GpuInfoRunner,
    /** VirGL-Server für RenderBackend.VIRGL (ADR-044); läuft nur zusammen mit der Sitzung. */
    private val virgl: VirglServer,
    private val processes: InstanceProcesses = InstanceProcesses(
        selfPid = android.os.Process.myPid(),
        signal = { pid, sig -> android.os.Process.sendSignal(pid, sig) },
    ),
    /** RECORD_AUDIO erteilt? Ohne Berechtigung startet die Mikrofon-Brücke nicht. */
    private val micPermission: () -> Boolean = { false },
) {
    /** Laufende oder zuletzt gestartete Sitzung. */
    data class Active(
        val instanceId: String,
        val user: GuestUser,
        val session: DesktopSession,
        val options: DesktopOptions,
        /** Gesetzt, wenn VirGL gewählt war, der Server aber nicht startete (Rückfall auf llvmpipe). */
        val renderFallback: String? = null,
    )

    /** Ergebnis des Grafik-Selbsttests: [gl] null = Gasttest nicht gelaufen. */
    data class GraphicsSelfTest(val report: GpuReport?, val gl: GlSelfTest?, val lines: List<String>)

    private val _active = MutableStateFlow<Active?>(null)
    val active: StateFlow<Active?> = _active.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<DesktopState> = _active
        .flatMapLatest { it?.session?.state ?: flowOf(DesktopState.Stopped) }
        .stateIn(scope, SharingStarted.Eagerly, DesktopState.Stopped)

    private val lock = Mutex()
    private var audio: AudioBridge? = null
    private var mic: MicBridge? = null
    private val audioLock = Any()

    /** App-Start, der auf die Desktop-Sitzung wartet: Instanz zu Desktop-ID. */
    @Volatile private var pendingLaunch: Pair<String, String>? = null

    private val _audioMuted = MutableStateFlow(false)
    /** Ton der laufenden Sitzung stummgeschaltet (die Audio-Brücke liest dann nicht). */
    val audioMuted: StateFlow<Boolean> = _audioMuted.asStateFlow()
    @Volatile private var lastGpuReport: Pair<GpuReport?, List<String>>? = null

    private val _events = MutableStateFlow<List<String>>(emptyList())
    /** Sitzungsereignisse (unerwartetes Ende, Startfehler, nachgeräumte Prozesse) für die Diagnose. */
    val events: StateFlow<List<String>> = _events.asStateFlow()

    private fun event(text: String) {
        val time = java.time.LocalTime.now().withNano(0)
        _events.value = (_events.value + "$time $text").takeLast(MAX_EVENTS)
    }

    init {
        // Foreground Service genau so lange, wie eine Sitzung startet oder läuft.
        scope.launch {
            var previous: DesktopState = DesktopState.Stopped
            state.collect { s ->
                if (s is DesktopState.Failed && previous !is DesktopState.Failed) {
                    event((if (previous is DesktopState.Running) "Desktop unerwartet beendet: " else "Desktop-Start fehlgeschlagen: ") + s.reason)
                }
                previous = s
                when (s) {
                    DesktopState.Starting, is DesktopState.Running, DesktopState.Stopping -> foreground.acquire(FOREGROUND_KEY)
                    DesktopState.Stopped, is DesktopState.Failed -> foreground.release(FOREGROUND_KEY)
                }
                val active = _active.value
                synchronized(audioLock) {
                    if (s is DesktopState.Running && active != null && active.options.audio) {
                        if (audio == null) audio = AudioBridge(active.session.audioFifo).also { it.muted = _audioMuted.value; it.start() }
                        if (mic == null && active.options.microphone && micPermission()) mic = MicBridge(active.session.micFifo).also { it.start() }
                    } else if (s !is DesktopState.Running) {
                        audio?.stop()
                        audio = null
                        mic?.stop()
                        mic = null
                    }
                }
                val pending = pendingLaunch
                if (pending != null && active != null && pending.first == active.instanceId) {
                    if (s is DesktopState.Running) {
                        pendingLaunch = null
                        if (!active.session.requestLaunch(pending.second)) event("Start von ${pending.second} nicht möglich")
                    } else if (s is DesktopState.Failed) {
                        pendingLaunch = null
                        event("Start von ${pending.second} abgebrochen: Desktop nicht gestartet")
                    }
                }
                if (s == DesktopState.Stopped || s is DesktopState.Failed) {
                    // Unter dem Lock: ein gleichzeitiger (Neu-)Start hat den Server schon wieder gestartet.
                    scope.launch {
                        lock.withLock {
                            val now = _active.value ?: return@withLock
                            val st = now.session.state.value
                            if (st == DesktopState.Stopped || st is DesktopState.Failed) {
                                virgl.stop(virglSocket(now.instanceId))
                                sweep(now.instanceId)
                            }
                        }
                    }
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
                // Rückfall auf llvmpipe, wenn der VirGL-Server nicht startet (das Gast-Skript prüft den Socket erneut).
                var effective = options
                var fallback: String? = null
                if (options.render == RenderBackend.VIRGL && !startVirgl(instanceId)) {
                    effective = options.copy(render = RenderBackend.SOFTWARE)
                    fallback = "VirGL-Server startete nicht – Software-Rendering (llvmpipe). " + virgl.log.takeLast(3).joinToString(" | ")
                }
                if (effective.render == RenderBackend.SOFTWARE) virgl.stop(virglSocket(instanceId))
                _active.value = Active(instanceId, user, session, effective, fallback)
                session.start(mode, effective)
            }
        }
    }

    /**
     * Grafik-Selbsttest (ADR-044), nur ohne laufende Sitzung: Geräteanalyse mit Rendertest auf dem
     * Android-GLES-Treiber, dann VirGL-Server starten und im Gast dasselbe Prüfbild mit VirGL und
     * mit llvmpipe rendern. Hardwarebeschleunigung gilt nur bei korrektem Bild auf einem
     * Hardware-Treiber als nachgewiesen, nie wegen eines Renderer-Namens.
     */
    suspend fun graphicsSelfTest(instanceId: String, user: GuestUser): GraphicsSelfTest = lock.withLock {
        val lines = ArrayList<String>()
        val (report, raw) = gpuInfo.run().also { lastGpuReport = it }
        lines += "Android-Geräteanalyse:"
        lines += report?.summary() ?: (listOf("keine Ausgabe von ${GpuInfoRunner.GPUINFO}") + raw)
        val state = _active.value?.session?.state?.value
        if (state is DesktopState.Running || state == DesktopState.Starting || state == DesktopState.Stopping) {
            lines += "Desktop läuft – der Gasttest läuft nur bei beendeter Sitzung."
            return@withLock GraphicsSelfTest(report, null, lines)
        }
        if (linux.isLocked(instanceId)) {
            lines += "Instanz ist gesperrt (Sicherung läuft)."
            return@withLock GraphicsSelfTest(report, null, lines)
        }
        val socket = virglSocket(instanceId)
        if (!startVirgl(instanceId)) lines += "VirGL-Server startete nicht: " + virgl.log.takeLast(5).joinToString(" | ")
        try {
            val command = GuestCommand(
                listOf(DesktopSupport.GUEST_COMMAND, "gltest"),
                user,
                environment = mapOf("AETHER_DISPLAY_DIR" to DesktopSupport.GUEST_DISPLAY_DIR),
            )
            val bindings = listOf(Binding(paths.displayDir(instanceId).path, DesktopSupport.GUEST_DISPLAY_DIR))
            val result = linux.environment(instanceId).run(command, SELF_TEST_TIMEOUT, bindings)
            val gl = GlSelfTest.parse(result.stdout)
            lines += "Gasttest (Mesa im Gast, Prüfbild 512×512):"
            result.stdout.firstOrNull { it.startsWith("GLTEST_BUILD=") }?.let { lines += it }
            result.launchError?.let { lines += "Start fehlgeschlagen: $it" }
            if (result.timedOut) lines += "Zeitüberschreitung"
            fun describe(name: String, r: org.aetherlinux.runtime.gpu.GlTestRun) =
                "$name: ${r.result ?: "kein Ergebnis"}; Renderer ${r.renderer ?: "?"}; ${r.msPerFrame?.let { String.format(java.util.Locale.GERMANY, "%.2f ms/Bild", it) } ?: "-"}"
            lines += describe("VirGL", gl.virgl)
            lines += describe("llvmpipe", gl.llvmpipe)
            lines += when {
                gl.hardwareFaster -> "Ergebnis: Hardwarebeschleunigung nachgewiesen und schneller als llvmpipe – „Automatisch“ nutzt VirGL."
                gl.hardwareWorks -> "Ergebnis: VirGL rendert korrekt auf der GPU, ist hier aber nicht schneller – „Automatisch“ bleibt bei llvmpipe."
                gl.virgl.ok -> "Ergebnis: VirGL rendert, aber nicht auf einem Hardware-Treiber – keine Hardwarebeschleunigung."
                else -> "Ergebnis: keine Hardwarebeschleunigung – Software-Rendering (llvmpipe) bleibt aktiv."
            }
            if (!gl.virgl.ok) lines += result.stderr.takeLast(10)
            GraphicsSelfTest(report, gl, lines)
        } finally {
            virgl.stop(socket)
        }
    }

    /** GPU-Abschnitt des Diagnoseberichts: letzte Geräteanalyse (sonst neu) und Server-Protokoll. */
    suspend fun gpuDiagnostics(): List<String> {
        val (report, raw) = lastGpuReport ?: gpuInfo.run().also { lastGpuReport = it }
        return buildList {
            _active.value?.let { add("Sitzung: Grafik ${it.options.render.key}" + (it.renderFallback?.let { f -> " ($f)" } ?: "")) }
            addAll(report?.lines ?: raw)
            add("-- VirGL-Server (letzte Zeilen):")
            addAll(virgl.log.takeLast(40))
        }
    }

    /**
     * Reste der beendeten Sitzung (z. B. von D-Bus gestartete Dienste, die sich gelöst haben)
     * beenden; Terminals und Autostart der Instanz bleiben unberührt. Nur unter [lock] aufrufen,
     * damit keine neu startende Sitzung getroffen wird.
     */
    private suspend fun sweep(instanceId: String) = withContext(Dispatchers.IO) {
        val rootfs = paths.rootfsDir(instanceId)
        val left = runCatching { processes.scan(rootfs, withMemory = false).processes }.getOrDefault(emptyList())
            .filter { it.role == InstanceProcesses.Role.DESKTOP }
            .map { it.pid to it.startTime }.toSet()
        if (left.isEmpty()) return@withContext
        val r = processes.terminate(rootfs, graceMillis = 3_000, which = { (it.pid to it.startTime) in left })
        event("Nach dem Desktop-Ende ${left.size} Restprozesse beendet" + (if (r.killed > 0) " (${r.killed} hart)" else "") +
            (if (!r.success) ", ${r.remaining.size} laufen weiter" else ""))
    }

    private suspend fun startVirgl(instanceId: String): Boolean {
        val dir = paths.displayDir(instanceId).toPath()
        Files.createDirectories(dir)
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"))
        return virgl.start(virglSocket(instanceId))
    }

    private fun virglSocket(instanceId: String) = File(paths.displayDir(instanceId), VirglServer.SOCKET)

    /** Stumm: die Brücke liest weiter (keine volle Pipe im Gast), gibt aber nichts aus. */
    fun setAudioMuted(muted: Boolean) {
        _audioMuted.value = muted
        synchronized(audioLock) { audio?.muted = muted }
    }

    enum class LaunchResult { STARTED, NEEDS_DESKTOP, REFUSED }

    /**
     * Startet eine grafische Anwendung ([desktopId] = Name der `.desktop`-Datei) in der laufenden
     * Sitzung der Instanz, mit deren Display-, D-Bus-, Audio- und GL-Umgebung. Läuft dort keine
     * Sitzung, wird der Start vorgemerkt ([LaunchResult.NEEDS_DESKTOP]: der Aufrufer startet den
     * Desktop) und nach dem Start ausgeführt.
     */
    fun launchApp(instanceId: String, desktopId: String): LaunchResult {
        if (!DesktopSession.DESKTOP_ID.matches(desktopId) || linux.isLocked(instanceId)) return LaunchResult.REFUSED
        lastLaunch = desktopId
        val active = _active.value
        if (active != null && active.instanceId == instanceId && active.session.state.value is DesktopState.Running) {
            return if (active.session.requestLaunch(desktopId)) LaunchResult.STARTED else LaunchResult.REFUSED
        }
        pendingLaunch = instanceId to desktopId
        return LaunchResult.NEEDS_DESKTOP
    }

    /** Zuletzt angeforderte Anwendung (für das Startprotokoll). */
    @Volatile var lastLaunch: String? = null
        private set

    /** Ausgabe der zuletzt gestarteten Anwendung (null = kein Protokoll). */
    fun launchLog(desktopId: String): List<String>? = _active.value?.session?.launchLog(desktopId)

    fun stop() {
        scope.launch { lock.withLock { _active.value?.session?.stop() } }
    }

    /** Beendet die Sitzung und wartet, bis ihre Prozesse beendet sind (Instanz stoppen, Sicherung). */
    suspend fun stopNow() {
        lock.withLock { _active.value?.session?.stop() }
    }

    /** Neustart mit neuen Start-Einstellungen (Grafikmodus, Audio …). */
    fun restartWith(mode: DisplayMode, options: DesktopOptions) {
        val active = _active.value ?: return
        scope.launch {
            lock.withLock { active.session.stop() }
            start(active.instanceId, active.user, mode, options)
        }
    }


    private companion object {
        const val FOREGROUND_KEY = "desktop"
        const val MAX_EVENTS = 50

        /** Fünf Programme zu je höchstens 45 s plus Prüfungen. */
        val DIAGNOSE_TIMEOUT = 6.minutes

        /** Bau von aether-gltest plus zwei Läufe zu je höchstens 300 s. */
        val SELF_TEST_TIMEOUT = 15.minutes
    }
}
