package org.aetherlinux.session

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.aetherlinux.engine.terminal.GuestTerminalSession
import org.aetherlinux.engine.terminal.TerminalSettingsStore
import org.aetherlinux.linux.ForegroundRequests
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.process.ProcessTree

/**
 * Verwaltet alle interaktiven Terminal-Sitzungen der App. Sitzungen gehören
 * zum Anwendungsprozess, nicht zu einem Bildschirm: Navigation, Tab-Wechsel
 * und Konfigurationsänderungen beenden sie nicht. Solange eine Sitzung läuft,
 * hält ein Foreground Service den Prozess am Leben (ADR-026).
 *
 * Alle öffentlichen Methoden müssen auf dem Main-Thread aufgerufen werden
 * (Vorgabe der Termux-Engine, ADR-027).
 */
class SessionManager(
    private val context: Context,
    private val linux: LinuxManager,
    private val foreground: ForegroundRequests,
    private val settings: TerminalSettingsStore,
    private val scope: CoroutineScope,
    private val processTree: ProcessTree = ProcessTree(),
) {
    private val _sessions = MutableStateFlow<List<GuestTerminalSession>>(emptyList())
    val sessions: StateFlow<List<GuestTerminalSession>> = _sessions.asStateFlow()

    /** Anzahl der Host-Prozesse aller Sitzungen (PRoot + Gast-Prozesse). */
    private val _processCount = MutableStateFlow(0)
    val processCount: StateFlow<Int> = _processCount.asStateFlow()

    private var nextId = 1

    private val callbacks = object : GuestTerminalSession.Callbacks {
        override fun onFinished(session: GuestTerminalSession, exitCode: Int) {
            foreground.release(key(session))
        }

        override fun onCopyToClipboard(session: GuestTerminalSession, text: String) {
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("Aether Linux Terminal", text))
        }

        override fun onPasteRequested(session: GuestTerminalSession) {
            clipboardText()?.let(session::paste)
        }
    }

    init {
        scope.launch {
            while (isActive) {
                val running = _sessions.value.filter { it.isRunning }
                _processCount.value = if (running.isEmpty()) 0 else {
                    val snapshot = runCatching { processTree.snapshot() }.getOrDefault(emptyList())
                    running.sumOf { 1 + processTree.descendantsOf(it.pid, snapshot).size }
                }
                delay(2_000)
            }
        }
    }

    /**
     * Öffnet und startet eine Sitzung. [script] = `null` startet die
     * Login-Shell des Benutzers (aus /etc/passwd: bash, zsh oder fish), sonst
     * läuft das Skript in bash und die Sitzung wechselt danach in die
     * Login-Shell, damit die Ausgabe lesbar bleibt.
     */
    fun open(instanceId: String, user: GuestUser, title: String, script: String? = null, workingDirectory: String? = null): GuestTerminalSession {
        checkMainThread()
        val environment = linux.environment(instanceId)
        // Aktuelle Login-Shell lesen (kann in der App oder im Gast geändert worden sein).
        val guestUser = GuestUsers.find(environment.files, user.name) ?: user
        val shell = guestUser.shell
        val argv = if (script == null) {
            listOf(shell, "--login")
        } else {
            listOf(
                "/bin/bash", "--login", "-c",
                "$script; echo; echo \"[Exit \$?] – Shell bleibt geöffnet\"; exec $shell --login",
            )
        }
        val command = GuestCommand(argv, guestUser, workingDirectory = workingDirectory ?: guestUser.home, environment = TERMINAL_ENVIRONMENT)
        val spec = environment.launchSpec(command, timeout = 3650.days)
        val session = GuestTerminalSession(
            id = nextId++,
            instanceId = instanceId,
            userName = guestUser.name,
            label = title,
            spec = spec,
            transcriptRows = settings.settings.value.scrollbackLines,
            callbacks = callbacks,
        )
        foreground.acquire(key(session))
        _sessions.update { it + session }
        // Sofort starten: Auch ein nie angezeigter Hintergrund-Tab führt sein Skript aus.
        session.start()
        return session
    }

    /** Neue Sitzung desselben Benutzers in derselben Instanz (neuer Tab, Teilung). */
    fun openLike(template: GuestTerminalSession): GuestTerminalSession {
        val files = linux.environment(template.instanceId).files
        val user = GuestUsers.find(files, template.userName) ?: GuestUser.ROOT
        return open(template.instanceId, user, user.name)
    }

    fun find(id: Int?): GuestTerminalSession? = _sessions.value.firstOrNull { it.id == id }

    /** Beendet eine Sitzung (SIGHUP, dann SIGKILL) und entfernt ihren Tab. */
    fun close(session: GuestTerminalSession) {
        checkMainThread()
        session.terminate()
        foreground.release(key(session))
        _sessions.update { list -> list - session }
    }

    /** Beendet alle Sitzungen (Benachrichtigungsaktion „Alles beenden“). */
    fun terminateAll() {
        _sessions.value.forEach { it.terminate() }
    }

    fun runningCount(): Int = _sessions.value.count { it.isRunning }

    fun clipboardText(): String? {
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }
    }

    private fun key(session: GuestTerminalSession) = "session-${session.id}"

    private fun checkMainThread() =
        check(Looper.myLooper() == Looper.getMainLooper()) { "SessionManager must be used on the main thread" }

    companion object {
        /**
         * Terminal-Variablen jeder Sitzung. TERM=xterm-256color setzt bereits
         * PRoot (ProotCommandBuilder); COLORTERM meldet True Color (Termux-Engine: 24 Bit).
         */
        val TERMINAL_ENVIRONMENT = mapOf("COLORTERM" to "truecolor")
    }
}
