package org.aetherlinux.runtime.process

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.aetherlinux.runtime.api.LaunchSpec

/** Ein von Aether gestarteter, noch laufender Host-Prozess. */
data class TrackedProcess(
    val handle: Long,
    val executable: String,
    val startedAtMillis: Long,
)

/**
 * Buchführung über alle direkt gestarteten Host-Prozesse.
 *
 * Android 12+ beendet systemweit mehr als 32 „Phantom-Prozesse“
 * (docs/FEASIBILITY.md §4.2). Der Supervisor macht die Anzahl sichtbar,
 * damit die UI rechtzeitig warnen kann. Enkelprozesse (unter PRoot) werden
 * ab Phase 4 über /proc gezählt.
 */
class ProcessSupervisor(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val nextHandle = AtomicLong(1)
    private val _processes = MutableStateFlow<List<TrackedProcess>>(emptyList())
    val processes: StateFlow<List<TrackedProcess>> = _processes.asStateFlow()

    fun register(spec: LaunchSpec): Long {
        val handle = nextHandle.getAndIncrement()
        _processes.update { it + TrackedProcess(handle, spec.executable.name, clock()) }
        return handle
    }

    fun unregister(handle: Long) {
        _processes.update { list -> list.filterNot { it.handle == handle } }
    }

    companion object {
        /** Standardgrenze des Android-Phantom-Process-Killers (systemweit!). */
        const val ANDROID_PHANTOM_PROCESS_LIMIT = 32
    }
}
