package org.aetherlinux.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.aetherlinux.compat.CompatibilityChecker
import org.aetherlinux.linux.LinuxManager
import org.aetherlinux.runtime.api.LinuxRuntime
import org.aetherlinux.runtime.linux.setup.InstallProfile
import org.aetherlinux.runtime.linux.setup.ProfileSizes

/**
 * Einrichtungsassistent: Prüfungen (Schritte 2–6), Auswahl (7–8) und
 * Installation (9–15) über [LinuxManager]. [resumeInstanceId]: eine
 * vorhandene, unvollständige Installation verfolgen bzw. fortsetzen.
 */
class SetupWizardViewModel(
    private val linux: LinuxManager,
    private val checker: CompatibilityChecker,
    private val runtime: LinuxRuntime,
    private val dataDirectory: File,
    /** Freier Speicher (Android: StorageManager, inklusive freigebbarem Cache). */
    private val freeSpace: (File) -> Long,
    resumeInstanceId: String? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(SetupWizardUiState())
    val state: StateFlow<SetupWizardUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            runCatching { ProfileSizes.bundled }.onSuccess { s -> _state.update { it.copy(sizes = s) } }
            refreshStorage()
        }
        val pending = resumeInstanceId ?: linux.pendingSetup()?.record?.instanceId
        if (pending != null) attach(pending)
        viewModelScope.launch {
            linux.setup.collect { map ->
                _state.update { s -> s.instanceId?.let { id -> s.copy(setup = map[id] ?: s.setup) } ?: s }
            }
        }
    }

    private fun attach(instanceId: String) {
        val setup = linux.setup.value[instanceId] ?: linux.setupStore(instanceId).load()?.let { org.aetherlinux.linux.SetupState(it) }
        _state.update { s ->
            val next = s.copy(instanceId = instanceId, setup = setup)
            next.copy(step = next.installStep ?: WizardStep.DOWNLOAD)
        }
    }

    fun runChecks() {
        if (_state.value.checking) return
        _state.update { it.copy(checking = true, checkError = null) }
        viewModelScope.launch {
            try {
                val availability = runtime.availability()
                _state.update { it.copy(runtime = availability) }
                val report = checker.check()
                _state.update { it.copy(checking = false, report = report) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(checking = false, checkError = "Prüfung fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}") }
            }
            refreshStorage()
        }
    }

    private fun refreshStorage() {
        val free = runCatching { freeSpace(dataDirectory) }.getOrNull()
        _state.update { it.copy(freeBytes = free) }
    }

    fun next() {
        val s = _state.value
        if (s.blocker != null || s.step.isInstallStep) return
        if (s.step == WizardStep.USER) return start()
        val target = WizardStep.entries[s.step.ordinal + 1]
        if (target == WizardStep.DEVICE && s.report == null) runChecks()
        if (target == WizardStep.STORAGE) refreshStorage()
        _state.update { it.copy(step = target) }
    }

    fun back() {
        val s = _state.value
        if (s.step.isInstallStep || s.step == WizardStep.WELCOME) return
        _state.update { it.copy(step = WizardStep.entries[s.step.ordinal - 1]) }
    }

    /** Springt zu einem bereits besuchten Schritt (1–8) zurück. */
    fun goTo(step: WizardStep) {
        val s = _state.value
        if (step.isInstallStep || s.step.isInstallStep || step.ordinal > s.step.ordinal) return
        _state.update { it.copy(step = step) }
    }

    fun selectProfile(profile: InstallProfile) = _state.update { it.copy(profile = profile) }
    fun setUserName(name: String) = _state.update { it.copy(userName = name.lowercase().trim()) }
    fun setCreateUser(create: Boolean) = _state.update { it.copy(createUser = create) }
    fun setInstanceName(name: String) = _state.update { it.copy(instanceName = name.take(64)) }

    private fun start() {
        val s = _state.value
        if (s.starting || s.blocker != null) return
        _state.update { it.copy(starting = true, startError = null) }
        viewModelScope.launch {
            try {
                val instance = linux.startSetup(s.instanceName.trim(), s.profile, s.userName.takeIf { s.createUser })
                _state.update { it.copy(starting = false, instanceId = instance.id, setup = linux.setup.value[instance.id], step = WizardStep.DOWNLOAD) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(starting = false, startError = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun cancelInstall() {
        _state.value.instanceId?.let(linux::cancel)
    }

    fun resumeInstall() {
        _state.value.instanceId?.let(linux::resumeSetup)
    }

    /** Nach Bestätigung im Dialog: alles dieser Installation löschen, zurück zur Profilauswahl. */
    fun resetInstall() {
        val id = _state.value.instanceId ?: return
        viewModelScope.launch {
            linux.resetSetup(id)
            refreshStorage()
            _state.update { it.copy(instanceId = null, setup = null, step = WizardStep.PROFILE) }
        }
    }

    fun logFile(): File? = _state.value.instanceId?.let { linux.setupStore(it).logFile }
}
