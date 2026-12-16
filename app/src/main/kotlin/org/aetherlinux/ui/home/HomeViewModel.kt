package org.aetherlinux.ui.home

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
import org.aetherlinux.runtime.api.LinuxRuntime
import org.aetherlinux.runtime.api.RuntimeAvailability
import org.aetherlinux.runtime.process.ProcessSupervisor

data class HomeUiState(
    val instances: List<Instance> = emptyList(),
    val runtimeId: String = "",
    val runtimeAvailability: RuntimeAvailability? = null,
    val trackedProcesses: Int = 0,
    val loadError: String? = null,
)

class HomeViewModel(
    private val instances: InstanceRepository,
    private val runtime: LinuxRuntime,
    supervisor: ProcessSupervisor,
    private val install: suspend (name: String, user: String?) -> Instance = { _, _ -> error("Installation nicht verfügbar") },
) : ViewModel() {
    private val availability = MutableStateFlow<RuntimeAvailability?>(null)
    private val loadError = MutableStateFlow<String?>(null)

    val state: StateFlow<HomeUiState> = combine(
        instances.instances,
        availability,
        supervisor.processes,
        loadError,
    ) { list, avail, procs, error ->
        HomeUiState(list, runtime.id, avail, procs.size, error)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState(runtimeId = runtime.id))

    init {
        viewModelScope.launch {
            runCatching { instances.load() }.onFailure { loadError.value = it.message ?: it.toString() }
            availability.value = runtime.availability()
        }
    }

    /** Legt eine Instanz an und startet Download, Prüfung, Entpacken und Einrichtung. */
    fun createInstance(name: String, user: String?, onCreated: (Instance) -> Unit) {
        viewModelScope.launch {
            runCatching { install(name.trim().ifEmpty { "Arch Linux ARM" }, user?.trim()?.ifEmpty { null }) }
                .onSuccess(onCreated)
                .onFailure { loadError.value = it.message ?: it.toString() }
        }
    }
}
