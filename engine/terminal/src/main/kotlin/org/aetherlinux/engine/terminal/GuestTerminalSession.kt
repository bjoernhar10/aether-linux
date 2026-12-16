package org.aetherlinux.engine.terminal

import android.os.Handler
import android.os.Looper
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.aetherlinux.runtime.api.LaunchSpec

/**
 * Eine interaktive Sitzung im Linux-Gast: der PRoot-Prozess aus [spec] läuft an
 * einem echten Pseudo-Terminal (termux.c), die Ausgabe verarbeitet der
 * Termux-[com.termux.terminal.TerminalEmulator] (ADR-027).
 *
 * Die Sitzung lebt unabhängig von einer Ansicht: Eine [com.termux.view.TerminalView]
 * hängt sich über [screenListener] an und wieder ab (Tab-/Bildschirmwechsel),
 * Prozess, Bildschirminhalt und Scrollback bleiben erhalten.
 *
 * Threading: Anlegen, [start], [terminate] und alle Rückrufe laufen auf dem
 * Main-Thread (Vorgabe der Termux-Engine, die Ausgabe über einen Handler verarbeitet).
 */
class GuestTerminalSession(
    val id: Int,
    val instanceId: String,
    val userName: String,
    /** Anzeigename, bis das Programm per OSC einen eigenen Titel setzt. */
    val label: String,
    spec: LaunchSpec,
    transcriptRows: Int,
    private val callbacks: Callbacks,
) {
    /** Ereignisse, die die App behandelt (Zwischenablage, Lebenszyklus). */
    interface Callbacks {
        fun onFinished(session: GuestTerminalSession, exitCode: Int)
        fun onCopyToClipboard(session: GuestTerminalSession, text: String)
        fun onPasteRequested(session: GuestTerminalSession)
        fun onBell(session: GuestTerminalSession) {}
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow<TerminalState>(TerminalState.Starting)
    val state: StateFlow<TerminalState> = _state.asStateFlow()

    private val _title = MutableStateFlow(label)
    /** Fenstertitel (OSC 0/2 des Programms) oder [label]. */
    val title: StateFlow<String> = _title.asStateFlow()

    /** Wird bei jeder Bildschirmänderung aufgerufen; gesetzt von der angezeigten View. */
    var screenListener: (() -> Unit)? = null

    val terminal: TerminalSession

    init {
        check(Looper.myLooper() == Looper.getMainLooper()) { "GuestTerminalSession must be created on the main thread" }
        val environment = buildList {
            val inherited = if (spec.inheritEnvironment) System.getenv() else emptyMap()
            (inherited + spec.environment).forEach { (k, v) -> add("$k=$v") }
        }
        terminal = TerminalSession(
            spec.executable.absolutePath,
            (spec.workingDirectory ?: java.io.File("/")).absolutePath,
            // argv[0] gehört bei termux.c zum Argument-Array.
            (listOf(spec.executable.absolutePath) + spec.arguments).toTypedArray(),
            environment.toTypedArray(),
            transcriptRows,
            Client(),
        )
    }

    val pid: Int get() = (state.value as? TerminalState.Running)?.pid ?: -1

    val isRunning: Boolean get() = state.value is TerminalState.Running

    /**
     * Startet den Prozess mit einer vorläufigen Größe, auch wenn noch keine
     * View sichtbar ist (z. B. Sitzung in einem Hintergrund-Tab). Die View
     * passt die Größe beim Anhängen an.
     */
    fun start(columns: Int = 80, rows: Int = 24, cellWidthPx: Int = 0, cellHeightPx: Int = 0) {
        if (state.value != TerminalState.Starting || terminal.emulator != null) return
        try {
            terminal.updateSize(columns, rows, cellWidthPx, cellHeightPx)
        } catch (e: RuntimeException) {
            // termux.c meldet Fehler beim Öffnen des PTY oder bei fork() als RuntimeException.
            startError = e.message ?: e.toString()
            _state.value = TerminalState.Exited(-1)
            callbacks.onFinished(this, -1)
        }
    }

    /** Fehlermeldung, falls der Prozess nicht gestartet werden konnte. */
    var startError: String? = null
        private set

    /** Text (z. B. aus der Zwischenablage) einfügen; berücksichtigt Bracketed Paste. */
    fun paste(text: String) {
        terminal.emulator?.paste(text)
    }

    /**
     * Beendet die Sitzung wie das Schließen eines Terminalfensters: SIGHUP an
     * die Prozessgruppe des Sitzungsleiters (PRoot), nach [graceMillis] SIGKILL.
     * PRoot läuft mit `--kill-on-exit`, der Kernel beendet dann alle Gast-Prozesse
     * (PTRACE_O_EXITKILL) – auch Hintergrundjobs in anderen Prozessgruppen.
     */
    fun terminate(graceMillis: Long = 2_000) {
        val pid = pid
        if (pid <= 0) {
            if (state.value == TerminalState.Starting) _state.value = TerminalState.Exited(0)
            return
        }
        signal(-pid, OsConstants.SIGHUP)
        mainHandler.postDelayed({ if (terminal.isRunning) terminal.finishIfRunning() }, graceMillis)
    }

    private fun signal(target: Int, signal: Int) {
        try {
            Os.kill(target, signal)
        } catch (e: ErrnoException) {
            Log.w(TAG, "kill($target, $signal): ${e.message}")
        }
    }

    private inner class Client : TerminalSessionClient {
        override fun onTextChanged(changedSession: TerminalSession) {
            screenListener?.invoke()
        }

        override fun onTitleChanged(changedSession: TerminalSession) {
            _title.value = changedSession.title?.takeIf { it.isNotBlank() } ?: label
        }

        override fun onSessionFinished(finishedSession: TerminalSession) {
            val code = finishedSession.exitStatus
            _state.value = TerminalState.Exited(code)
            screenListener?.invoke()
            callbacks.onFinished(this@GuestTerminalSession, code)
        }

        override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {
            if (!text.isNullOrEmpty()) callbacks.onCopyToClipboard(this@GuestTerminalSession, text)
        }

        override fun onPasteTextFromClipboard(session: TerminalSession?) = callbacks.onPasteRequested(this@GuestTerminalSession)

        override fun onBell(session: TerminalSession) = callbacks.onBell(this@GuestTerminalSession)

        override fun onColorsChanged(session: TerminalSession) {
            screenListener?.invoke()
        }

        override fun onTerminalCursorStateChange(state: Boolean) {
            screenListener?.invoke()
        }

        override fun setTerminalShellPid(session: TerminalSession, pid: Int) {
            _state.value = if (pid > 0) TerminalState.Running(pid) else TerminalState.Exited(-1)
        }

        override fun getTerminalCursorStyle(): Int? = null

        override fun logError(tag: String?, message: String?) { Log.e(tag ?: TAG, message.orEmpty()) }
        override fun logWarn(tag: String?, message: String?) { Log.w(tag ?: TAG, message.orEmpty()) }
        override fun logInfo(tag: String?, message: String?) { Log.i(tag ?: TAG, message.orEmpty()) }
        override fun logDebug(tag: String?, message: String?) {}
        override fun logVerbose(tag: String?, message: String?) {}
        override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) { Log.e(tag ?: TAG, message, e) }
        override fun logStackTrace(tag: String?, e: Exception?) { Log.e(tag ?: TAG, "error", e) }
        override fun hasLogLevelDebug(): Boolean = false
        override fun hasLogLevelVerbose(): Boolean = false
    }

    private companion object {
        const val TAG = "AetherTerminal"
    }
}
