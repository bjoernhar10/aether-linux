package org.aetherlinux.session

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.aetherlinux.engine.terminal.TerminalEmulator
import org.aetherlinux.engine.terminal.TerminalSnapshot
import org.aetherlinux.engine.terminal.TerminalState
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.pty.PtyProcess

/**
 * Eine interaktive Linux-Sitzung: PRoot-Prozess am Pseudo-Terminal plus
 * Terminal-Emulation. Lesen erfolgt in einem eigenen Thread; die UI liest
 * Momentaufnahmen über [snapshot] und wird über [version] benachrichtigt.
 */
class LinuxSession(
    val id: Int,
    val instanceId: String,
    val title: String,
    spec: LaunchSpec,
    columns: Int,
    rows: Int,
    private val onExit: (LinuxSession) -> Unit,
) {
    private val process: PtyProcess = PtyProcess.start(spec, rows, columns)
    private val emulator = TerminalEmulator(columns, rows) { reply -> write(reply) }
    private val lock = Any()
    private val closing = AtomicBoolean(false)

    private val _state = MutableStateFlow<TerminalState>(TerminalState.Running)
    val state: StateFlow<TerminalState> = _state.asStateFlow()
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    /** PID des PRoot-Prozesses (Sitzungsleiter). */
    val pid: Int get() = process.pid

    val applicationCursorKeys: Boolean get() = synchronized(lock) { emulator.applicationCursorKeys }
    val bracketedPaste: Boolean get() = synchronized(lock) { emulator.bracketedPaste }

    init {
        Thread({ readLoop() }, "aether-pty-read-$id").apply { isDaemon = true }.start()
        Thread({ waitLoop() }, "aether-pty-wait-$id").apply { isDaemon = true }.start()
    }

    private fun readLoop() {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = process.output.read(buffer)
                if (n < 0) break
                synchronized(lock) { emulator.feed(buffer, 0, n) }
                _version.value++
            }
        } catch (_: IOException) {
            // EIO: alle Prozesse am PTY beendet
        }
    }

    private fun waitLoop() {
        val code = process.waitFor()
        _state.value = TerminalState.Exited(code)
        synchronized(lock) { emulator.feed("\r\n\u001b[2m[Sitzung beendet, Exit $code]\u001b[0m\r\n") }
        _version.value++
        process.closeTerminal()
        onExit(this)
    }

    fun snapshot(scrollOffset: Int = 0): TerminalSnapshot = synchronized(lock) { emulator.snapshot(scrollOffset) }

    fun scrollbackSize(): Int = synchronized(lock) { emulator.scrollbackSize }

    fun screenText(): String = synchronized(lock) { emulator.screenText() }

    fun write(bytes: ByteArray) {
        if (_state.value !is TerminalState.Running) return
        try {
            process.input.write(bytes)
            process.input.flush()
        } catch (_: IOException) {
            // Prozess bereits beendet
        }
    }

    fun resize(columns: Int, rows: Int) {
        synchronized(lock) {
            if (columns == emulator.columns && rows == emulator.rows) return
            emulator.resize(columns, rows)
        }
        if (_state.value is TerminalState.Running) process.resize(rows, columns)
        _version.value++
    }

    /**
     * Beendet die Sitzung: SIGHUP an die Prozessgruppe (wie beim Schließen
     * eines Terminals), nach [graceMillis] SIGKILL an PRoot. PRoot beendet mit
     * `--kill-on-exit` alle verbliebenen Gast-Prozesse.
     */
    fun terminate(graceMillis: Long = 2_000) {
        if (!closing.compareAndSet(false, true) || _state.value !is TerminalState.Running) return
        process.signal(PtyProcess.SIGHUP, group = true)
        Thread({
            Thread.sleep(graceMillis)
            if (_state.value is TerminalState.Running) process.signal(PtyProcess.SIGKILL, group = false)
        }, "aether-pty-kill-$id").apply { isDaemon = true }.start()
    }
}
