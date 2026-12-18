package org.aetherlinux.engine.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.aetherlinux.engine.desktop.vnc.VncAuth
import org.aetherlinux.rootfs.DesktopSupport
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.linux.LinuxEnvironment
import org.aetherlinux.runtime.proot.Binding

/**
 * Art der Desktop-Sitzung. PLASMA ist die echte KDE-Plasma-6-Sitzung (ADR-043); OPENBOX die
 * einfache X11-Sitzung mit Openbox und tint2 (ADR-030..032) – ausdrücklich kein KDE Plasma.
 */
enum class DesktopSessionType(val key: String, val title: String) {
    PLASMA("plasma", "KDE Plasma 6"),
    OPENBOX("openbox", "Openbox (einfache Sitzung, kein Plasma)"),
}

/**
 * Grafik der Linux-Anwendungen (ADR-044). SOFTWARE: Mesa llvmpipe auf der CPU. VIRGL: Mesa
 * `virpipe` schickt die OpenGL-Befehle an den VirGL-Server der App, der sie mit dem Android-
 * GLES-Treiber auf der GPU ausführt. Der Compositor (KWin bzw. Xvnc) rendert immer in Software.
 */
enum class RenderBackend(val key: String) { SOFTWARE("software"), VIRGL("virgl") }

/**
 * KWin-Effekte der Plasma-Sitzung (ADR-046). OFF: alle Übergänge und Weichzeichnen aus;
 * REDUCED: nur die teuren Effekte (Weichzeichnen, Kontrast) aus; FULL: KDE-Standard.
 */
enum class DesktopEffects(val key: String, val title: String) {
    OFF("off", "Aus"),
    REDUCED("reduced", "Reduziert"),
    FULL("full", "Voll (KDE-Standard)"),
}

/** Einstellungen, die beim Start der Sitzung gelten (Auflösung folgt danach per RFB). */
data class DesktopOptions(
    val audio: Boolean = false,
    /** XKB-Layout im Gast; „de“ = deutsche QWERTZ-Tastatur. */
    val keymap: String = "de",
    /** Höchstrate der VNC-Bildaktualisierungen (Xvnc `-FrameRate`). */
    val frameRate: Int = 30,
    /** Animationen der KDE-Anwendungen (kdeglobals AnimationDurationFactor). */
    val animations: Boolean = false,
    val session: DesktopSessionType = DesktopSessionType.PLASMA,
    val render: RenderBackend = RenderBackend.SOFTWARE,
    val effects: DesktopEffects = DesktopEffects.REDUCED,
    /** Dateiindizierung (Baloo); kostet CPU und Speicher, im Container selten nötig. */
    val indexing: Boolean = false,
    /** Plasma ohne Barrierefreiheits-, Energie- und Tray-Proxy-Dienste (ADR-046). */
    val slimServices: Boolean = true,
    /** Android-Mikrofon als PulseAudio-Quelle (nur mit [audio] und RECORD_AUDIO, ADR-047). */
    val microphone: Boolean = false,
) {
    init {
        require(KEYMAP.matches(keymap)) { "invalid keymap: $keymap" }
        require(frameRate in MIN_FRAME_RATE..MAX_FRAME_RATE) { "invalid frame rate: $frameRate" }
    }

    companion object {
        const val MIN_FRAME_RATE = 5
        const val MAX_FRAME_RATE = 60
        val KEYMAP = Regex("[a-z]{2,3}(\\([a-z0-9_]+\\))?")
    }
}

/**
 * Eine grafische Sitzung (ADR-030): `aether-desktop session` läuft als ein
 * PRoot-Prozessbaum, dessen Display-Verzeichnis ein privates App-Verzeichnis
 * ist (Bind-Mount nach `/run/aether-display`). Alle Netzwerk-Server dieses
 * Prozessbaums werden von PRoot an Loopback gebunden (`--loopback-bind`); der
 * VNC-Server selbst hat gar keinen TCP-Port, nur `vnc.sock` (Modus 0600) mit
 * zufälligem VNC-Passwort pro Start.
 *
 * Beenden: Die App legt `stop` an, das Gast-Skript beendet Xvnc, D-Bus und
 * alle Anwendungen geordnet; reicht das nicht, wird PRoot beendet, und
 * `--kill-on-exit` beendet jeden verbliebenen Gast-Prozess.
 */
class DesktopSession(
    private val env: LinuxEnvironment,
    /** Host-Verzeichnis; der Pfad muss kurz sein (Unix-Socket-Pfade ≤ 107 Byte). */
    val displayDirectory: File,
    private val user: GuestUser,
    private val scope: CoroutineScope,
    private val passwordSource: () -> String = VncAuth::randomPassword,
) {
    private val _state = MutableStateFlow<DesktopState>(DesktopState.Stopped)
    val state: StateFlow<DesktopState> = _state.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())

    /** Die letzten Zeilen der Gast-Ausgabe (Diagnose in der Oberfläche). */
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val lock = Mutex()
    private var job: Job? = null

    /** VNC-Passwort der laufenden Sitzung (nur im Speicher der App). */
    @Volatile
    var password: String? = null
        private set

    val socketFile: File get() = File(displayDirectory, SOCKET)
    val audioFifo: File get() = File(displayDirectory, AUDIO_FIFO)
    val micFifo: File get() = File(displayDirectory, MIC_FIFO)

    /**
     * Startet eine installierte Anwendung in der laufenden Sitzung (ADR-047): legt eine
     * Anforderung mit der .desktop-ID an, die das Gast-Skript liest. False ohne laufende Sitzung
     * oder bei ungültiger ID.
     */
    fun requestLaunch(desktopId: String): Boolean {
        if (!DESKTOP_ID.matches(desktopId) || _state.value !is DesktopState.Running) return false
        val dir = File(displayDirectory, LAUNCH_DIR).toPath()
        Files.createDirectories(dir)
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"))
        val tmp = Files.createTempFile(dir, "req", ".tmp")
        Files.write(tmp, desktopId.toByteArray())
        // Umbenennen ist atomar: das Skript sieht nur vollständige *.req-Dateien.
        Files.move(tmp, dir.resolve(tmp.fileName.toString().removeSuffix(".tmp") + ".req"), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        return true
    }

    /** Ausgabe der zuletzt gestarteten Instanz einer Anwendung (letzte Zeilen), null = keine. */
    fun launchLog(desktopId: String, lines: Int = 40): List<String>? {
        if (!DESKTOP_ID.matches(desktopId)) return null
        val f = File(File(displayDirectory, APP_LOG_DIR), "$desktopId.log")
        if (!f.isFile) return null
        return runCatching { f.readLines().takeLast(lines) }.getOrNull()
    }

    init {
        require(displayDirectory.isAbsolute) { "display directory must be absolute" }
        // sun_path: 108 Byte inkl. NUL – Reserve für Sockets unter xdg/ (z. B. xdg/pulse/native)
        require(File(displayDirectory, "xdg/" + "x".repeat(32)).path.length < 108) {
            "display directory path too long for unix sockets: $displayDirectory"
        }
    }

    suspend fun start(mode: DisplayMode, options: DesktopOptions = DesktopOptions()) = lock.withLock {
        val current = _state.value
        if (current is DesktopState.Starting || current is DesktopState.Running) return@withLock
        _state.value = DesktopState.Starting
        _log.value = emptyList()
        val pw = passwordSource()
        try {
            prepareDirectory(mode, options, pw)
        } catch (e: java.io.IOException) {
            _state.value = DesktopState.Failed("Display-Verzeichnis: ${e.message}")
            return@withLock
        }
        password = pw
        val command = GuestCommand(
            listOf("/" + DesktopSupport.GUEST_PATH, "session"),
            user,
            environment = mapOf("AETHER_DISPLAY_DIR" to DesktopSupport.GUEST_DISPLAY_DIR),
        )
        val bindings = listOf(Binding(displayDirectory.path, DesktopSupport.GUEST_DISPLAY_DIR))
        job = scope.launch {
            // Vorbereitung im Gast (Sperre durch Sicherung, resolv.conf, Hilfsskripte) kann
            // scheitern; das ist ein Startfehler, keine ungefangene Ausnahme im App-Scope.
            val events = try {
                env.stream(command, Duration.INFINITE, bindings, loopbackOnly = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = DesktopState.Failed("Start fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}")
                return@launch
            }
            val session = coroutineContext
            // Nicht bereit: kein ewiges „Startet“ mit laufenden Prozessen, sondern Fehler und Ende.
            val watcher = launch { if (!awaitReady(mode)) session.cancel() }
            events.collect { event ->
                when (event) {
                    is ProcessEvent.Stdout -> append(event.line)
                    is ProcessEvent.Stderr -> append(event.line)
                    is ProcessEvent.Finished -> {
                        watcher.cancel()
                        val r = event.result
                        _state.value = when {
                            _state.value == DesktopState.Stopping -> DesktopState.Stopped
                            _state.value is DesktopState.Failed -> _state.value
                            r.launchError != null -> DesktopState.Failed("Start fehlgeschlagen: ${r.launchError}")
                            r.exitCode == 0 -> DesktopState.Stopped
                            else -> DesktopState.Failed(failureText(r.exitCode))
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    /** Geordnet beenden; nach [grace] wird der Prozessbaum hart beendet. */
    /** [grace]: Plasma meldet sich geordnet ab (Skript: höchstens 10 s + 15 s). */
    suspend fun stop(grace: Duration = 40.seconds) = lock.withLock {
        val running = job ?: return@withLock
        if (_state.value is DesktopState.Stopped) return@withLock
        _state.value = DesktopState.Stopping
        try {
            File(displayDirectory, STOP).writeText("")
        } catch (e: java.io.IOException) {
            append("Stopp-Anforderung nicht geschrieben: ${e.message}")
        }
        if (withTimeoutOrNull(grace) { running.join() } == null) {
            append("Sitzung reagiert nicht – Prozesse werden beendet")
            running.cancel()
            running.join()
        }
        job = null
        password = null
        _state.value = DesktopState.Stopped
        cleanSecrets()
    }

    suspend fun restart(mode: DisplayMode, options: DesktopOptions = DesktopOptions()) {
        stop()
        start(mode, options)
    }

    /** false: nicht rechtzeitig bereit – die Sitzung ist dann als Fehler markiert und soll enden. */
    private suspend fun awaitReady(mode: DisplayMode): Boolean {
        val ready = File(displayDirectory, READY)
        // Erster Start eines Gerätes ist langsam (Schriftarten-Cache, D-Bus-Aktivierung).
        withTimeoutOrNull(READY_TIMEOUT) {
            while (!(ready.exists() && socketFile.exists())) delay(200.milliseconds)
        } ?: run {
            append("Sitzung nicht rechtzeitig bereit – wird beendet")
            _state.value = DesktopState.Failed(
                "Desktop wurde nicht innerhalb von ${READY_TIMEOUT.inWholeMinutes} Minuten bereit; Sitzung beendet – siehe Desktop-Diagnose",
            )
            try {
                File(displayDirectory, STOP).writeText("")
            } catch (_: java.io.IOException) {
            }
            // Geordnetes Ende abwarten (beendet diesen Watcher), sonst wird der Prozessbaum abgebrochen.
            delay(30.seconds)
            return false
        }
        if (_state.value == DesktopState.Starting) _state.value = DesktopState.Running(mode)
        return true
    }

    private fun prepareDirectory(mode: DisplayMode, options: DesktopOptions, pw: String) {
        val dir = displayDirectory.toPath()
        Files.createDirectories(dir)
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"))
        listOf(READY, STOP, SOCKET, AUDIO_FIFO, MIC_FIFO).forEach { File(displayDirectory, it).delete() }
        File(displayDirectory, LAUNCH_DIR).deleteRecursively() // keine alten Anforderungen
        writePrivate(PASSWORD, VncAuth.obfuscatedPasswordFile(pw))
        writePrivate(CONFIG, sessionConfig(mode, options).toByteArray())
    }

    private fun writePrivate(name: String, bytes: ByteArray) {
        val file = File(displayDirectory, name).toPath()
        Files.deleteIfExists(file)
        Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        Files.write(file, bytes)
    }

    private fun cleanSecrets() {
        File(displayDirectory, PASSWORD).delete()
        File(displayDirectory, XAUTHORITY).delete()
    }

    private fun append(line: String) {
        val lines = _log.value
        _log.value = (if (lines.size >= MAX_LOG) lines.drop(lines.size - MAX_LOG + 1) else lines) + line
    }

    private fun failureText(exit: Int?): String = when (exit) {
        2 -> "Display-Verzeichnis oder Passwort fehlt"
        3 -> "Desktop-Pakete fehlen – bitte zuerst installieren"
        4 -> "X11-Autorisierung (xauth) oder Bau der Plasma-Hilfsprogramme fehlgeschlagen – siehe session.log"
        5 -> "Anzeige-Server (Xvnc bzw. KWin/Plasma-Brücke) konnte nicht starten – siehe Desktop-Diagnose"
        null -> "Sitzung abgebrochen"
        // 128 + Signal: von außen beendet, z. B. SIGKILL (9) durch Android (Phantom-Prozess-Limit, Speichermangel).
        in 129..192 -> "Sitzung durch Signal ${exit - 128} beendet${if (exit == 137) " (SIGKILL – möglicherweise durch Android)" else ""}"
        else -> "Sitzung beendet mit Code $exit"
    } + (_log.value.lastOrNull()?.let { " ($it)" } ?: "")

    companion object {
        const val SOCKET = "vnc.sock"
        const val READY = "ready"
        const val STOP = "stop"
        const val PASSWORD = "vnc.passwd"
        const val CONFIG = "session.conf"
        const val XAUTHORITY = "xauthority"
        const val AUDIO_FIFO = "audio.fifo"
        const val MIC_FIFO = "mic.fifo"
        const val LAUNCH_DIR = "launch"
        const val APP_LOG_DIR = "apps"
        private const val MAX_LOG = 200
        private val READY_TIMEOUT = 5.minutes

        /** Gleiche Regel wie im Gast-Skript (launch_pending). */
        val DESKTOP_ID = Regex("[A-Za-z0-9][A-Za-z0-9._+-]{0,200}\\.desktop")

        /** Inhalt von `session.conf`; das Gast-Skript liest nur geprüfte Schlüssel. */
        fun sessionConfig(mode: DisplayMode, options: DesktopOptions): String = buildString {
            append("WIDTH=").append(mode.width.coerceIn(320, 8192)).append('\n')
            append("HEIGHT=").append(mode.height.coerceIn(240, 8192)).append('\n')
            append("DPI=").append(mode.dpi.coerceIn(48, 480)).append('\n')
            append("AUDIO=").append(if (options.audio) 1 else 0).append('\n')
            append("KEYMAP=").append(options.keymap).append('\n')
            append("FPS=").append(options.frameRate).append('\n')
            append("ANIMATIONS=").append(if (options.animations) 1 else 0).append('\n')
            append("SESSION=").append(options.session.key).append('\n')
            append("RENDER=").append(options.render.key).append('\n')
            append("EFFECTS=").append(options.effects.key).append('\n')
            append("INDEXING=").append(if (options.indexing) 1 else 0).append('\n')
            append("SERVICES=").append(if (options.slimServices) "minimal" else "full").append('\n')
            append("MIC=").append(if (options.audio && options.microphone) 1 else 0).append('\n')
        }
    }
}
