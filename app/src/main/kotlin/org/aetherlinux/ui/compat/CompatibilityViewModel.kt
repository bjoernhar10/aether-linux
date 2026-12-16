package org.aetherlinux.ui.compat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.aetherlinux.compat.CompatibilityChecker
import org.aetherlinux.compat.CompatibilityReport

data class CompatibilityUiState(
    val running: Boolean = false,
    val report: CompatibilityReport? = null,
    val error: String? = null,
)

class CompatibilityViewModel(private val checker: CompatibilityChecker) : ViewModel() {
    private val _state = MutableStateFlow(CompatibilityUiState())
    val state: StateFlow<CompatibilityUiState> = _state.asStateFlow()

    fun runCheck() {
        if (_state.value.running) return
        _state.update { it.copy(running = true, error = null) }
        viewModelScope.launch {
            try {
                val report = checker.check()
                _state.update { CompatibilityUiState(running = false, report = report) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(running = false, error = e.message ?: e.toString()) }
            }
        }
    }
}
