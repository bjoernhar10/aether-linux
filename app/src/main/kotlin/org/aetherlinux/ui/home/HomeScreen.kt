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
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import java.text.DateFormat
import java.util.Date
import org.aetherlinux.backup.BackupManifest
import org.aetherlinux.linux.InstanceManager.Companion.formatBytes
import org.aetherlinux.rootfs.Distributions
import org.aetherlinux.ui.instance.OperationCard
import org.aetherlinux.ui.instance.statusLabel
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(viewModel: HomeViewModel, onOpenInstance: (String) -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showInstall by remember { mutableStateOf(false) }
    var importConfirm by remember { mutableStateOf<Pair<Uri, BackupManifest>?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.readManifest(uri) { r ->
            r.onSuccess { importConfirm = uri to it }.onFailure { importError = it.message }
        }
    }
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
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { showInstall = true }) { Text("Neue Instanz …") }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/gzip", "application/x-gzip", "application/octet-stream")) },
                    enabled = state.importOperation?.finished != false,
                ) { Text("Importieren …") }
            }
        }
        state.importOperation?.let { op ->
            item { OperationCard(op, onCancel = viewModel::cancelImport, onDismiss = viewModel::dismissImport) }
        }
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
                        buildString {
                            append(instance.id)
                            append(" · ")
                            append(Distributions.bySourceId(instance.sourceId)?.displayName ?: instance.sourceId)
                            val act = state.activity[instance.id]
                            when {
                                instance.state != InstanceState.READY -> append(" · ${instance.state}")
                                act != null -> {
                                    append(" · ${statusLabel(act.status)}")
                                    if (act.terminalSessions > 0) append(" · ${act.terminalSessions} Terminal(s)")
                                    if (act.desktopActive) append(" · Desktop")
                                    if (act.processes.isNotEmpty()) append(" · ${formatBytes(act.memoryBytes)} RAM")
                                }
                            }
                            instance.defaultUser?.let { append(" · $it") }
                        },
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
            title = { Text("Neue Instanz") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Distribution", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Distributions.ALL.forEach { d ->
                            FilterChip(
                                selected = d == Distributions.ARCH_LINUX_ARM,
                                onClick = {},
                                enabled = d.installable,
                                label = { Text(if (d.installable) d.displayName else "${d.displayName} (geplant)") },
                            )
                        }
                    }
                    Text(
                        "Debian, Ubuntu, Fedora und Alpine Linux sind vorbereitet (Erkennung, Paketverwaltung), " +
                            "aber noch nicht installierbar.",
                        style = MaterialTheme.typography.bodySmall,
                    )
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

    importConfirm?.let { (uri, m) ->
        AlertDialog(
            onDismissRequest = { importConfirm = null },
            title = { Text("Instanz importieren?") },
            text = {
                Text(
                    "„${m.instance.name}“ (${m.instance.id}), gesichert am " +
                        DateFormat.getDateTimeInstance().format(Date(m.createdAtMillis)) +
                        ", ${m.entries} Einträge, ${formatBytes(m.contentBytes)}" +
                        (m.instance.distribution?.let { d -> ", ${Distributions.byId(d)?.displayName ?: d}" } ?: "") +
                        (m.instance.architecture?.let { " ($it)" } ?: "") +
                        ".\n\nDie Sicherung wird als neue Instanz angelegt, vollständig geprüft und entpackt. " +
                        "Bestehende Instanzen bleiben unverändert. Benötigt etwa ${formatBytes(m.contentBytes)} freien Speicher.",
                )
            },
            confirmButton = { TextButton(onClick = { importConfirm = null; viewModel.import(uri) }) { Text("Importieren") } },
            dismissButton = { TextButton(onClick = { importConfirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    importError?.let { err ->
        AlertDialog(
            onDismissRequest = { importError = null },
            title = { Text("Datei kann nicht importiert werden") },
            text = { Text(err) },
            confirmButton = { TextButton(onClick = { importError = null }) { Text("OK") } },
        )
    }
}
