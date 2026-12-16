package org.aetherlinux.ui.home

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.aetherlinux.R
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.runtime.api.RuntimeAvailability
import org.aetherlinux.runtime.process.ProcessSupervisor
import org.aetherlinux.ui.components.StatusCard

@Composable
fun HomeScreen(viewModel: HomeViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineMedium) }
        item {
            StatusCard(
                CheckStatus.INFO,
                stringResource(R.string.home_device),
                "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                stringResource(R.string.home_processes, state.trackedProcesses, ProcessSupervisor.ANDROID_PHANTOM_PROCESS_LIMIT),
            )
        }
        item {
            val availability = state.runtimeAvailability
            StatusCard(
                status = when (availability) {
                    RuntimeAvailability.Available -> CheckStatus.PASS
                    is RuntimeAvailability.Unavailable -> CheckStatus.INFO
                    null -> CheckStatus.INFO
                },
                title = "${stringResource(R.string.home_runtime)} (${state.runtimeId})",
                body = when (availability) {
                    RuntimeAvailability.Available -> stringResource(R.string.runtime_available)
                    is RuntimeAvailability.Unavailable -> availability.reason
                    null -> stringResource(R.string.working)
                },
            )
        }
        item { Text(stringResource(R.string.home_instances), style = MaterialTheme.typography.titleMedium) }
        state.loadError?.let { error ->
            item { StatusCard(CheckStatus.FAIL, stringResource(R.string.home_instances), stringResource(R.string.error_prefix, error)) }
        }
        if (state.instances.isEmpty()) {
            item { Text(stringResource(R.string.home_no_instances), style = MaterialTheme.typography.bodyMedium) }
        } else {
            items(state.instances, key = { it.id }) { instance ->
                StatusCard(CheckStatus.INFO, instance.name, "${instance.id} · ${instance.state}")
            }
        }
    }
}
