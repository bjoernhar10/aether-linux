package org.aetherlinux.ui.instance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.aetherlinux.instance.Instance
import org.aetherlinux.instance.InstanceRepository
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.linux.SetupProgress
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.linux.PackageProfiles
import org.aetherlinux.runtime.linux.RuntimeSelfTest
import org.aetherlinux.session.SessionManager

data class InstanceUiState(
    val instance: Instance? = null,
    val progress: SetupProgress? = null,
    val users: List<GuestUser> = emptyList(),
    val selfTest: List<RuntimeSelfTest.CheckResult> = emptyList(),
    val selfTestRunning: Boolean = false,
    val message: String? = null,
)

class InstanceViewModel(
    private val instanceId: String,
    repository: InstanceRepository,
    private val linux: LinuxManager,
    private val sessions: SessionManager,
) : ViewModel() {
    private val users = MutableStateFlow(linux.users(instanceId))
    private val selfTest = MutableStateFlow<List<RuntimeSelfTest.CheckResult>>(emptyList())
    private val selfTestRunning = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)

    val state: StateFlow<InstanceUiState> = combine(
        repository.instances, linux.progress, users, combine(selfTest, selfTestRunning, message) { a, b, c -> Triple(a, b, c) },
    ) { list, progress, u, (tests, running, msg) ->
        InstanceUiState(list.firstOrNull { it.id == instanceId }, progress[instanceId], u, tests, running, msg)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InstanceUiState())

    /** Öffnet eine Terminal-Sitzung; liefert die Sitzungs-Id für die Navigation. */
    fun openTerminal(user: GuestUser, title: String, script: String? = null): Int? =
        runCatching { sessions.open(instanceId, user, title, script).id }
            .onFailure { message.value = "Start fehlgeschlagen: ${it.message}" }
            .getOrNull()

    fun installDevTools(): Int? = openTerminal(GuestUser.ROOT, "Entwicklerwerkzeuge", PackageProfiles.DEVELOPMENT.installScript())
    fun installTerminalTools(): Int? = openTerminal(GuestUser.ROOT, "Terminal-Werkzeuge", PackageProfiles.TERMINAL.installScript())

    /** Setzt die Login-Shell; läuft sichtbar in einem Terminal (pacman-Ausgabe). */
    fun changeShell(user: GuestUser, shell: GuestUsers.LoginShell): Int? =
        openTerminal(GuestUser.ROOT, "Shell: ${shell.title}", GuestUsers.changeShellScript(user.name, shell))

    /** root und normale Benutzer mit ihrer aktuellen Login-Shell. */
    fun shellUsers(): List<GuestUser> {
        val files = linux.environment(instanceId).files
        return listOfNotNull(GuestUsers.find(files, "root")) + GuestUsers.list(files)
    }

    fun upgrade(): Int? = openTerminal(GuestUser.ROOT, "Aktualisierung", "pacman -Syu")

    fun addUser(name: String) {
        if (!GuestUsers.isValidName(name)) {
            message.value = "Ungültiger Benutzername (a–z, 0–9, _ und -, max. 32 Zeichen)"
            return
        }
        viewModelScope.launch {
            val result = linux.environment(instanceId).run(GuestCommand.script(GuestUsers.createUserScript(name)))
            message.value = if (result.succeeded) "Benutzer $name angelegt" else "useradd fehlgeschlagen: ${(result.stderr + result.stdout).lastOrNull()}"
            users.value = linux.users(instanceId)
        }
    }

    fun runSelfTest() {
        val instance = state.value.instance ?: return
        if (selfTestRunning.value) return
        selfTestRunning.value = true
        selfTest.value = emptyList()
        viewModelScope.launch {
            try {
                linux.selfTest(instance) { r -> selfTest.value = selfTest.value + r }
            } finally {
                selfTestRunning.value = false
            }
        }
    }

    fun retryInstall() = linux.install(instanceId)
    fun cancelInstall() = linux.cancel(instanceId)

    fun delete(onDone: () -> Unit) {
        val instance = state.value.instance ?: return
        viewModelScope.launch {
            sessions.sessions.value.filter { it.instanceId == instanceId }.forEach { sessions.close(it) }
            linux.delete(instance)
            onDone()
        }
    }

    fun dismissMessage() { message.value = null }

    fun selfTestReport(): String = buildString {
        appendLine("Aether Linux – Selbsttest (${state.value.instance?.name})")
        state.value.selfTest.forEach { r ->
            appendLine("[${r.outcome}] ${r.check.title}")
            r.output.lines().take(15).forEach { appendLine("    $it") }
        }
    }
}
