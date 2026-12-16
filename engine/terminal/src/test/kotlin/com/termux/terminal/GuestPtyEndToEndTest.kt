package com.termux.terminal

import android.view.KeyEvent
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import org.aetherlinux.core.DefaultDispatcherProvider
import org.aetherlinux.rootfs.RootfsLayout
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.linux.HostEnvironment
import org.aetherlinux.runtime.linux.LinuxEnvironment
import org.aetherlinux.runtime.linux.PackageProfiles
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.runBlocking
import org.aetherlinux.runtime.process.JvmProcessRunner
import org.aetherlinux.runtime.proot.Binding
import org.aetherlinux.runtime.proot.GuestBindings
import org.aetherlinux.runtime.proot.ProotConfig
import org.aetherlinux.runtime.proot.ProotRuntime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Ende-zu-Ende-Test des Terminals ohne Attrappen: dasselbe `termux.c` wie in
 * der App (für den Host gebaut) öffnet ein echtes PTY, darin läuft PRoot mit
 * dem Arch-Linux-ARM-RootFS (auf x86_64 über qemu-user), die Ausgabe wird vom
 * echten Termux-[TerminalEmulator] interpretiert, Tasten kommen aus dem
 * echten [KeyHandler]. Geprüft wird der Bildschirminhalt des Emulators.
 *
 * Nur aktiv mit `-Paether.e2e.dir=…` (siehe tools/runtime-e2e, `--terminal`).
 * Fehlen htop, tmux, neovim, zsh oder fish im RootFS, werden sie zuerst mit
 * pacman installiert (Profil „Terminal-Werkzeuge“).
 */
class GuestPtyEndToEndTest {
    private val dir = System.getProperty("aether.e2e.dir")
    private lateinit var env: LinuxEnvironment
    private val report = StringBuilder()
    private var pty: Pty? = null

    @Before
    fun setUp() {
        assumeTrue("E2E nur mit -Paether.e2e.dir", dir != null)
        env = environment(File(dir!!).absoluteFile)
        ensureTerminalPackages(env)
    }

    @After
    fun tearDown() {
        pty?.kill()
        if (dir != null && report.isNotEmpty()) {
            File(dir, "terminal-report.md").appendText(report.toString())
        }
    }

    private fun log(line: String) {
        println(line)
        report.append(line).append('\n')
    }

    private fun open(command: GuestCommand, columns: Int = 100, rows: Int = 30): Pty {
        val spec = env.launchSpec(command.copy(environment = command.environment + TERMINAL_ENV))
        return Pty(spec, columns, rows).also { pty = it }
    }

    private fun aether(): GuestUser = GuestUsers.find(env.files, "aether") ?: GuestUser.ROOT

    @Test
    fun bashColorsUnicodeAndResize() {
        val t = open(GuestCommand(listOf("/bin/bash", "--login"), aether()))
        t.awaitScreen("Prompt", 180) { PROMPT.containsMatchIn(it) }
        t.type("echo T=\$TERM C=\$(tput colors) CT=\$COLORTERM L=\$LANG\r")
        t.awaitScreen("TERM/Farben", 60) { it.contains("T=xterm-256color C=256 CT=truecolor") }

        // True Color (SGR 38;2) und 256er-Palette (SGR 38;5)
        t.type("printf '\\e[38;2;255;100;0mTRUE\\e[0m \\e[38;5;196mPAL\\e[0m\\n'\r")
        t.awaitScreen("Farbausgabe", 60) { it.lines().any { l -> l.startsWith("TRUE PAL") } }
        val (row, col) = t.find("TRUE PAL")
        val trueFg = TextStyle.decodeForeColor(t.style(row, col))
        assertEquals("True-Color-Vordergrund", 0xFFFF6400.toInt(), trueFg)
        assertEquals("256er-Palette", 196, TextStyle.decodeForeColor(t.style(row, col + 5)))
        log("- True Color: Zelle trägt 0x${Integer.toHexString(trueFg)}, Palette: 196")

        // UTF-8 und breite Zeichen: 日本 belegt vier Spalten.
        t.type("printf 'U:äöüß€→日本|\\n'\r")
        t.awaitScreen("UTF-8", 60) { it.lines().any { l -> l.startsWith("U:äöüß€→日本|") } }
        val (urow, _) = t.find("U:äöüß€→日本|")
        val line = t.rowText(urow)
        assertEquals("Spalte des | nach breiten Zeichen", '|', t.charAt(urow, 2 + 6 + 4))
        log("- UTF-8-Zeile: `$line`")

        // Resize über TIOCSWINSZ → SIGWINCH → stty sieht neue Größe
        t.resize(132, 40)
        t.type("stty size\r")
        t.awaitScreen("stty size", 60) { it.contains("40 132") }
        log("- Resize auf 132×40: `stty size` meldet 40 132")

        t.type("exit\r")
        assertEquals(0, t.awaitExit(60))
    }

    @Test
    fun htopStartsAndQuitsWithF10() {
        val t = open(GuestCommand(listOf("/usr/bin/htop"), aether()))
        t.awaitScreen("htop-Oberfläche", 240) { it.contains("F10Quit") || it.contains("F10 Quit") }
        assertTrue("htop nutzt den alternativen Puffer", t.alternateBuffer())
        log("- htop: Oberfläche im alternativen Puffer, Fußzeile: `${t.lineContaining("F10").trim()}`")
        t.key(KeyEvent.KEYCODE_F10)
        assertEquals(0, t.awaitExit(120))
        log("- htop mit F10 beendet (exit 0)")
    }

    @Test
    fun tmuxSplitsAndNeovimEditsUtf8() {
        val user = aether()
        val t = open(GuestCommand(listOf("/bin/bash", "--login"), user))
        t.awaitScreen("Prompt", 180) { PROMPT.containsMatchIn(it) }
        t.type("tmux -L aether-e2e new-session\r")
        t.awaitScreen("tmux-Statuszeile", 240) { t.rowText(29).contains("[0]") }
        t.type("\u0002%") // Ctrl-b %: vertikal teilen
        t.awaitScreen("geteilte Fenster", 120) { s -> s.lines().count { it.contains('│') } > 10 }
        log("- tmux: Statuszeile `${t.rowText(29).trim()}`, Trennlinie │ sichtbar")
        t.type("tmux -L aether-e2e kill-server\r")
        t.awaitScreen("tmux beendet", 120) { it.contains("exited") || it.contains("server exited") || !t.alternateBuffer() }

        val file = "/tmp/aether-e2e-nvim.txt"
        t.type("rm -f $file; nvim --clean $file\r")
        t.awaitScreen("Neovim", 240) { t.alternateBuffer() && it.contains("aether-e2e-nvim.txt") }
        t.type("ihallo äß 日本")
        t.key(KeyEvent.KEYCODE_ESCAPE)
        t.type(":wq\r")
        t.awaitScreen("zurück in bash", 120) { !t.alternateBuffer() }
        t.type("cat $file; echo RC=\$?\r")
        t.awaitScreen("Dateiinhalt", 60) { it.contains("hallo äß 日本") && it.contains("RC=0") }
        log("- Neovim: Text mit Umlauten/CJK eingegeben, mit :wq gespeichert, `cat` bestätigt")
        t.type("exit\r")
        assertEquals(0, t.awaitExit(60))
    }

    @Test
    fun zshAndFishRunInteractively() {
        val user = aether()
        val z = open(GuestCommand(listOf("/usr/bin/zsh", "-f", "-i"), user))
        z.type("echo ZV=\$ZSH_VERSION\r")
        z.awaitScreen("zsh", 180) { it.contains(Regex("ZV=\\d")) }
        log("- zsh: `${z.lineContaining("ZV=")}`")
        z.type("exit\r")
        assertEquals(0, z.awaitExit(60))

        val f = open(GuestCommand(listOf("/usr/bin/fish", "--no-config", "-i"), user))
        f.type("echo FV=\$FISH_VERSION\r")
        f.awaitScreen("fish", 240) { it.contains(Regex("FV=\\d")) }
        log("- fish: `${f.lineContaining("FV=")}`")
        f.type("exit\r")
        assertEquals(0, f.awaitExit(60))
    }

    /** Ein Gast-Prozess an einem echten PTY, ausgewertet vom echten Termux-Emulator. */
    private inner class Pty(spec: LaunchSpec, columns: Int, rows: Int) {
        private val pid: Int
        private val fd: Int
        private val emulator: TerminalEmulator
        private val output: FileOutputStream
        @Volatile private var exitCode: Int? = null
        private val client = QuietClient()

        init {
            val env = (if (spec.inheritEnvironment) System.getenv() else emptyMap()) + spec.environment
            val pidOut = IntArray(1)
            fd = JNI.createSubprocess(
                spec.executable.path, spec.workingDirectory?.path ?: "/",
                (listOf(spec.executable.path) + spec.arguments).toTypedArray(),
                env.map { (k, v) -> "$k=$v" }.toTypedArray(), pidOut, rows, columns, 10, 20,
            )
            pid = pidOut[0]
            val descriptor = FileDescriptor().also { d ->
                FileDescriptor::class.java.getDeclaredField("fd").apply { isAccessible = true }.setInt(d, fd)
            }
            output = FileOutputStream(descriptor)
            emulator = TerminalEmulator(object : TerminalOutput() {
                override fun write(data: ByteArray, offset: Int, count: Int) = synchronized(output) { output.write(data, offset, count) }
                override fun titleChanged(oldTitle: String?, newTitle: String?) = Unit
                override fun onCopyTextToClipboard(text: String?) = Unit
                override fun onPasteTextFromClipboard() = Unit
                override fun onBell() = Unit
                override fun onColorsChanged() = Unit
            }, columns, rows, 10, 20, 2000, client)
            Thread({
                val input = FileInputStream(descriptor)
                val buffer = ByteArray(65536)
                while (true) {
                    val n = try { input.read(buffer) } catch (_: Exception) { -1 }
                    if (n <= 0) break
                    synchronized(this) { emulator.append(buffer, n) }
                }
            }, "pty-reader").apply { isDaemon = true }.start()
            Thread({ exitCode = JNI.waitFor(pid) }, "pty-waiter").apply { isDaemon = true }.start()
        }

        fun type(text: String) = synchronized(output) { output.write(text.toByteArray()); output.flush() }

        fun key(keyCode: Int, mods: Int = 0) {
            val code = synchronized(this) {
                KeyHandler.getCode(keyCode, mods, emulator.isCursorKeysApplicationMode, emulator.isKeypadApplicationMode)
            } ?: error("kein Code für $keyCode")
            type(code)
        }

        fun resize(columns: Int, rows: Int) {
            synchronized(this) { emulator.resize(columns, rows, 10, 20) }
            JNI.setPtyWindowSize(fd, rows, columns, 10, 20)
        }

        fun screen(): String = synchronized(this) {
            emulator.screen.getSelectedText(0, 0, emulator.mColumns - 1, emulator.mRows - 1, false, false)
        }

        fun rowText(row: Int): String = synchronized(this) {
            emulator.screen.getSelectedText(0, row, emulator.mColumns - 1, row, false, false)
        }

        fun charAt(row: Int, column: Int): Char = synchronized(this) {
            emulator.screen.mLines[emulator.screen.externalToInternalRow(row)]
                .let { r -> r.mText[r.findStartOfColumn(column)] }
        }

        fun style(row: Int, column: Int): Long = synchronized(this) { emulator.screen.getStyleAt(row, column) }

        fun alternateBuffer(): Boolean = synchronized(this) { emulator.isAlternateBufferActive }

        /** Zeile, die mit [text] beginnt (also Ausgabe, nicht die Befehlszeile). */
        fun find(text: String): Pair<Int, Int> {
            val rows = synchronized(this) { emulator.mRows }
            for (r in 0 until rows) {
                if (rowText(r).startsWith(text)) return r to 0
            }
            error("„$text“ nicht auf dem Bildschirm:\n${screen()}")
        }

        fun lineContaining(text: String) = screen().lines().last { text in it }.trim()

        fun awaitScreen(what: String, seconds: Int, condition: (String) -> Boolean) {
            val deadline = System.currentTimeMillis() + seconds * 1000L
            while (System.currentTimeMillis() < deadline) {
                if (condition(screen())) return
                if (exitCode != null) break
                Thread.sleep(100)
            }
            throw AssertionError("Zeitüberschreitung/Ende beim Warten auf $what (exit=$exitCode). Bildschirm:\n${screen()}")
        }

        fun awaitExit(seconds: Int): Int {
            val deadline = System.currentTimeMillis() + seconds * 1000L
            while (exitCode == null && System.currentTimeMillis() < deadline) Thread.sleep(100)
            return exitCode ?: throw AssertionError("Prozess $pid nicht beendet. Bildschirm:\n${screen()}")
        }

        fun kill() {
            if (exitCode == null) runCatching { ProcessBuilder("kill", "-9", "-$pid").start().waitFor() }
            JNI.close(fd)
        }
    }

    private class QuietClient : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) = Unit
        override fun onTitleChanged(changedSession: TerminalSession) = Unit
        override fun onSessionFinished(finishedSession: TerminalSession) = Unit
        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) = Unit
        override fun onPasteTextFromClipboard(session: TerminalSession?) = Unit
        override fun onBell(session: TerminalSession) = Unit
        override fun onColorsChanged(session: TerminalSession) = Unit
        override fun onTerminalCursorStateChange(state: Boolean) = Unit
        override fun setTerminalShellPid(session: TerminalSession, pid: Int) = Unit
        override fun getTerminalCursorStyle(): Int? = null
        override fun logError(tag: String?, message: String?) = System.err.println("E/$tag: $message")
        override fun logWarn(tag: String?, message: String?) = System.err.println("W/$tag: $message")
        override fun logInfo(tag: String?, message: String?) = Unit
        override fun logDebug(tag: String?, message: String?) = Unit
        override fun logVerbose(tag: String?, message: String?) = Unit
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) = System.err.println("E/$tag: $message $e")
        override fun logStackTrace(tag: String?, e: Exception?) = System.err.println("E/$tag: $e")
        override fun hasLogLevelDebug() = false
        override fun hasLogLevelVerbose() = false
    }

    private fun environment(base: File): LinuxEnvironment {
        val prop = { k: String -> File(System.getProperty("aether.e2e.$k") ?: error("aether.e2e.$k fehlt")) }
        val config = ProotConfig(
            prootExecutable = prop("proot"),
            loaderExecutable = prop("loader"),
            tmpDirectory = File(base, "proot-tmp").apply { mkdirs() },
            qemuExecutable = System.getProperty("aether.e2e.qemu")?.let(::File),
        )
        val extraBindings = System.getProperty("aether.e2e.cabundle")?.let {
            listOf(Binding(it, "/etc/ssl/certs/ca-certificates.crt"))
        }.orEmpty()
        return LinuxEnvironment(
            rootfs = RootfsLayout(File(base, "instance/rootfs")).root.absoluteFile,
            stateDirectory = File(base, "instance/state"),
            runtime = ProotRuntime(config),
            runner = JvmProcessRunner(DefaultDispatcherProvider),
            host = object : HostEnvironment {
                override fun nameservers() =
                    File("/etc/resolv.conf").readLines().filter { it.startsWith("nameserver") }.map { it.substringAfter("nameserver").trim() }
                override fun facts() = GuestBindings.HostFacts(
                    Runtime.getRuntime().availableProcessors(),
                    File("/proc/uptime").readText().substringBefore('.').toLong(),
                    System.getProperty("os.version"),
                )
            },
            extraBindings = extraBindings,
        )
    }

    private companion object {
        @Volatile var packagesChecked = false

        /** Installiert das Profil „Terminal-Werkzeuge“ (wie der Knopf in der App), falls nötig. */
        fun ensureTerminalPackages(env: LinuxEnvironment) {
            if (packagesChecked) return
            runBlocking {
                val packages = PackageProfiles.TERMINAL.packages
                if (!env.run(GuestCommand.script("pacman -Q ${packages.joinToString(" ")}"), 5.minutes).succeeded) {
                    val install = env.run(GuestCommand.script(PackageProfiles.TERMINAL.installScript()), 2.hours)
                    assertTrue("Installation ${packages.joinToString()}:\n${(install.stdout + install.stderr).takeLast(20).joinToString("\n")}", install.succeeded)
                }
            }
            packagesChecked = true
        }

        /** Dieselbe Terminal-Umgebung, die die App für Sitzungen setzt. */
        val PROMPT = Regex("(?m)\\$\\s*$")
        val TERMINAL_ENV = mapOf("TERM" to "xterm-256color", "COLORTERM" to "truecolor", "LANG" to "C.UTF-8")
    }
}
