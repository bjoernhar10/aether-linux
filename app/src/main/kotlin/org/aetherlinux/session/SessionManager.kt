package org.aetherlinux.session

import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.aetherlinux.engine.terminal.TerminalState
import org.aetherlinux.linux.ForegroundRequests
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.process.ProcessTree

/** Verwaltet alle interaktiven Sitzungen der App. */
class SessionManager(
    private val linux: LinuxManager,
    private val foreground: ForegroundRequests,
    private val scope: CoroutineScope,
    private val processTree: ProcessTree = ProcessTree(),
) {
    private val _sessions = MutableStateFlow<List<LinuxSession>>(emptyList())
    val sessions: StateFlow<List<LinuxSession>> = _sessions.asStateFlow()

    /** Anzahl der Host-Prozesse aller Sitzungen (PRoot + Gast-Prozesse). */
    private val _processCount = MutableStateFlow(0)
    val processCount: StateFlow<Int> = _processCount.asStateFlow()

    private var nextId = 1

    init {
        scope.launch {
            while (isActive) {
                val running = _sessions.value.filter { it.state.value is TerminalState.Running }
                _processCount.value = if (running.isEmpty()) 0 else {
                    val snapshot = runCatching { processTree.snapshot() }.getOrDefault(emptyList())
                    running.sumOf { 1 + processTree.descendantsOf(it.pid, snapshot).size }
                }
                delay(2_000)
            }
        }
    }

    /**
     * Öffnet eine Sitzung. [script] = `null` startet eine Login-Shell, sonst
     * läuft das Skript in einer Login-Shell und die Sitzung bleibt danach offen.
     */
    fun open(instanceId: String, user: GuestUser, title: String, script: String? = null, columns: Int = 80, rows: Int = 24): LinuxSession {
        val command = if (script == null) {
            GuestCommand.loginShell(user)
        } else {
            // Nach dem Skript in eine interaktive Shell wechseln, damit die Ausgabe lesbar bleibt.
            GuestCommand(listOf(user.shell, "--login", "-c", "$script; echo; echo \"[Exit \$?] – Shell bleibt geöffnet\"; exec ${user.shell} --login"), user)
        }
        val spec = linux.environment(instanceId).launchSpec(command, timeout = 3650.days)
        val key = "session-${nextId}"
        foreground.acquire(key)
        val session = try {
            LinuxSession(nextId++, instanceId, title, spec, columns, rows) { ended ->
                foreground.release("session-${ended.id}")
            }
        } catch (e: Exception) {
            foreground.release(key)
            throw e
        }
        _sessions.update { it + session }
        return session
    }

    fun close(session: LinuxSession) {
        session.terminate()
        _sessions.update { list -> list - session }
    }

    /** Entfernt beendete Sitzungen aus der Liste. */
    fun removeExited() = _sessions.update { list -> list.filter { it.state.value is TerminalState.Running } }

    fun terminateAll() {
        _sessions.value.forEach { it.terminate() }
    }

    fun runningCount(): Int = _sessions.value.count { it.state.value is TerminalState.Running }
}
