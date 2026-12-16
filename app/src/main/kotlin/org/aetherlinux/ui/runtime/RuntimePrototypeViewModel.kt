package org.aetherlinux.ui.runtime

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.aetherlinux.runtime.nativeprobe.ProbeExecutor
import org.aetherlinux.runtime.nativeprobe.ProbeRun

data class RuntimeUiState(
    val running: Boolean = false,
    val run: ProbeRun? = null,
    val error: String? = null,
)

class RuntimePrototypeViewModel(private val probe: ProbeExecutor) : ViewModel() {
    private val _state = MutableStateFlow(RuntimeUiState())
    val state: StateFlow<RuntimeUiState> = _state.asStateFlow()

    fun execute() {
        if (_state.value.running) return
        _state.update { it.copy(running = true, error = null) }
        viewModelScope.launch {
            try {
                val run = probe.run()
                _state.update { RuntimeUiState(running = false, run = run) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(running = false, error = e.message ?: e.toString()) }
            }
        }
    }
}

/** Klartext-Zusammenfassung zum Teilen (nur auf Nutzeraktion, ADR-007). */
fun ProbeRun.toShareText(): String = buildString {
    appendLine("Aether Linux – Runtime-Prototyp")
    appendLine("Programm: ${packaging.executable}")
    packaging.checks.forEach { appendLine("[${if (it.passed) "ok" else "FEHLER"}] ${it.id}: ${it.detail}") }
    noopExecution?.let { appendLine("noop: exit=${it.exitCode} ${it.launchError ?: ""}".trimEnd()) }
    probeExecution?.let { result ->
        appendLine("probe: exit=${result.exitCode}, ${result.durationMillis} ms")
        result.stdout.forEach { appendLine(it) }
        result.stderr.forEach { appendLine("stderr: $it") }
    }
}
