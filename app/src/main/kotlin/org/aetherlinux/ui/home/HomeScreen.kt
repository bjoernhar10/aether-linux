package org.aetherlinux.ui.home

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.aetherlinux.instance.InstanceState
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
fun HomeScreen(viewModel: HomeViewModel, onOpenInstance: (String) -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showInstall by remember { mutableStateOf(false) }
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
        item { Button(onClick = { showInstall = true }) { Text(stringResource(R.string.install_arch)) } }
        state.loadError?.let { error ->
            item { StatusCard(CheckStatus.FAIL, stringResource(R.string.home_instances), stringResource(R.string.error_prefix, error)) }
        }
        if (state.instances.isEmpty()) {
            item { Text(stringResource(R.string.home_no_instances), style = MaterialTheme.typography.bodyMedium) }
        } else {
            items(state.instances, key = { it.id }) { instance ->
                Box(Modifier.clickable { onOpenInstance(instance.id) }) {
                    StatusCard(
                        when (instance.state) {
                            InstanceState.READY -> CheckStatus.PASS
                            InstanceState.BROKEN -> CheckStatus.FAIL
                            else -> CheckStatus.INFO
                        },
                        instance.name,
                        "${instance.id} · ${instance.state}" + (instance.defaultUser?.let { " · $it" } ?: ""),
                    )
                }
            }
        }
    }

    if (showInstall) {
        var name by remember { mutableStateOf("Arch Linux ARM") }
        var user by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showInstall = false },
            title = { Text(stringResource(R.string.install_arch)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.install_dialog_text))
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.install_name)) }, singleLine = true)
                    OutlinedTextField(user, { user = it.lowercase().trim() }, label = { Text(stringResource(R.string.install_user)) }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showInstall = false
                    viewModel.createInstance(name, user) { onOpenInstance(it.id) }
                }) { Text(stringResource(R.string.install_start)) }
            },
            dismissButton = { TextButton(onClick = { showInstall = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
