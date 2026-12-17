package org.aetherlinux.ui.instance

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import android.net.Uri
import kotlinx.coroutines.flow.update
import org.aetherlinux.backup.BackupManifest
import org.aetherlinux.backup.BackupNaming
import org.aetherlinux.desktop.DesktopManager
import org.aetherlinux.engine.terminal.GuestTerminalSession
import org.aetherlinux.instance.Instance
import org.aetherlinux.instance.InstanceConfig
import org.aetherlinux.linux.BackupEntry
import org.aetherlinux.linux.InstanceActivity
import org.aetherlinux.linux.InstanceManager
import org.aetherlinux.linux.InstanceOperation
import org.aetherlinux.linux.InstanceStatus
import org.aetherlinux.linux.StorageReport
import org.aetherlinux.rootfs.InstalledSystem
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
    val activity: InstanceActivity = InstanceActivity(),
    val operation: InstanceOperation? = null,
    val sessions: List<GuestTerminalSession> = emptyList(),
    val autostartLog: List<String> = emptyList(),
    val system: InstalledSystem? = null,
    val storage: StorageReport? = null,
    val storageLoading: Boolean = false,
    val backups: List<BackupEntry> = emptyList(),
) {
    val busy: Boolean get() = operation?.finished == false || activity.status == InstanceStatus.BUSY ||
        activity.status == InstanceStatus.STARTING || activity.status == InstanceStatus.STOPPING
}

/** Zusatzinformationen, die nur bei Bedarf geladen werden. */
private data class Details(
    val system: InstalledSystem? = null,
    val storage: StorageReport? = null,
    val storageLoading: Boolean = false,
    val backups: List<BackupEntry> = emptyList(),
)

class InstanceViewModel(
    private val instanceId: String,
    repository: InstanceRepository,
    private val linux: LinuxManager,
    private val sessions: SessionManager,
    private val manager: InstanceManager,
    private val desktop: DesktopManager,
) : ViewModel() {
    private val details = MutableStateFlow(Details(backups = manager.backups(instanceId)))
    private val users = MutableStateFlow(linux.users(instanceId))
    private val selfTest = MutableStateFlow<List<RuntimeSelfTest.CheckResult>>(emptyList())
    private val selfTestRunning = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)

    private val base = combine(
        repository.instances, linux.progress, users, combine(selfTest, selfTestRunning, message) { a, b, c -> Triple(a, b, c) },
    ) { list, progress, u, (tests, running, msg) ->
        InstanceUiState(list.firstOrNull { it.id == instanceId }, progress[instanceId], u, tests, running, msg)
    }

    private val runtime = combine(manager.activity, manager.operations, manager.messages, manager.autostartLog, sessions.sessions) { act, ops, msgs, log, list ->
        RuntimeView(act[instanceId] ?: InstanceActivity(), ops[instanceId], msgs[instanceId], log[instanceId].orEmpty(), list.filter { it.instanceId == instanceId })
    }

    private data class RuntimeView(
        val activity: InstanceActivity,
        val operation: InstanceOperation?,
        val message: String?,
        val autostartLog: List<String>,
        val sessions: List<GuestTerminalSession>,
    )

    val state: StateFlow<InstanceUiState> = combine(base, runtime, details) { b, r, d ->
        b.copy(
            message = b.message ?: r.message,
            activity = r.activity,
            operation = r.operation,
            sessions = r.sessions,
            autostartLog = r.autostartLog,
            system = d.system,
            storage = d.storage,
            storageLoading = d.storageLoading,
            backups = d.backups,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InstanceUiState())

    init {
        refreshSystem()
    }

    // --- Lebenszyklus und Metadaten

    fun start() = manager.start(instanceId)
    fun stop() = manager.stop(instanceId)
    fun restart() = manager.restart(instanceId)
    fun stopDesktop() = desktop.stop()
    fun closeSession(session: GuestTerminalSession) = sessions.close(session)

    fun rename(name: String, onResult: (List<String>) -> Unit) {
        viewModelScope.launch { onResult(manager.rename(instanceId, name)) }
    }

    fun updateConfig(config: InstanceConfig, onResult: (List<String>) -> Unit) {
        viewModelScope.launch { onResult(manager.updateConfig(instanceId, config)) }
    }

    fun refreshSystem() {
        viewModelScope.launch {
            val system = runCatching { manager.installedSystem(instanceId) }.getOrNull()
            details.update { it.copy(system = system) }
        }
    }

    fun refreshStorage() {
        if (details.value.storageLoading) return
        details.update { it.copy(storageLoading = true) }
        viewModelScope.launch {
            val report = runCatching { manager.storage(instanceId) }.getOrNull()
            details.update { it.copy(storage = report, storageLoading = false, backups = manager.backups(instanceId)) }
        }
    }

    fun refreshBackups() {
        details.update { it.copy(backups = manager.backups(instanceId)) }
        refreshSystem()
    }

    // --- Sicherungen

    fun createBackup() = manager.createBackup(instanceId)
    fun exportInstance(uri: Uri) = manager.exportInstance(instanceId, uri)
    fun exportBackup(backup: BackupEntry, uri: Uri) = manager.exportBackup(instanceId, backup.file, uri)
    fun verifyBackup(backup: BackupEntry) = manager.verifyBackup(instanceId, backup.file)
    fun deleteBackup(backup: BackupEntry) = manager.deleteBackup(instanceId, backup.file)
    fun restore(backup: BackupEntry) = manager.restore(instanceId, backup.file)
    fun restore(uri: Uri) = manager.restore(instanceId, uri)
    fun cancelOperation() = manager.cancelOperation(instanceId)
    fun dismissOperation() = manager.dismissOperation(instanceId)

    /** Liest das Manifest zur Anzeige im Bestätigungsdialog. */
    fun readManifest(uri: Uri, onResult: (Result<BackupManifest>) -> Unit) {
        viewModelScope.launch { onResult(runCatching { manager.readManifest(uri) }) }
    }

    fun readManifest(backup: BackupEntry, onResult: (Result<BackupManifest>) -> Unit) {
        viewModelScope.launch { onResult(runCatching { manager.readManifest(backup.file) }) }
    }

    fun suggestedExportName(): String = BackupNaming.fileName(instanceId, System.currentTimeMillis())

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

    /** Stoppt alle Prozesse der Instanz und löscht sie samt internen Sicherungen. */
    fun delete(onDone: () -> Unit) = manager.delete(instanceId, onDone)

    fun dismissMessage() {
        message.value = null
        manager.dismissMessage(instanceId)
    }

    fun selfTestReport(): String = buildString {
        appendLine("Aether Linux – Selbsttest (${state.value.instance?.name})")
        state.value.selfTest.forEach { r ->
            appendLine("[${r.outcome}] ${r.check.title}")
            r.output.lines().take(15).forEach { appendLine("    $it") }
        }
    }
}
