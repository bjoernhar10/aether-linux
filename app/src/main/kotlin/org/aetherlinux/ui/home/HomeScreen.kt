package org.aetherlinux.ui.home

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import org.aetherlinux.instance.Instance
import org.aetherlinux.linux.InstanceActivity
import org.aetherlinux.linux.InstanceStatus
import org.aetherlinux.ui.components.EmptyState
import org.aetherlinux.ui.components.IconBadge
import org.aetherlinux.ui.components.InlineMessage
import org.aetherlinux.ui.components.PageHeader
import org.aetherlinux.ui.components.Panel
import org.aetherlinux.ui.components.SectionLabel
import org.aetherlinux.ui.components.StatusChip
import org.aetherlinux.ui.components.Tone
import org.aetherlinux.ui.theme.AetherIcons
import org.aetherlinux.ui.theme.AetherText
import org.aetherlinux.ui.theme.Spacing
import androidx.compose.foundation.layout.Arrangement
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

/**
 * Liste der Linux-Instanzen (Bereich „Linux-Instanzen“). Auf breiten Fenstern
 * steht rechts daneben die Detailansicht der gewählten Instanz.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InstancesScreen(
    viewModel: HomeViewModel,
    onOpenInstance: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
    /** Vom Dashboard angefordert: Dialog „Neue Instanz“ sofort öffnen. */
    createRequest: Boolean = false,
    onCreateHandled: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showInstall by remember { mutableStateOf(false) }
    LaunchedEffect(createRequest) {
        if (createRequest) {
            showInstall = true
            onCreateHandled()
        }
    }
    var importConfirm by remember { mutableStateOf<Pair<Uri, BackupManifest>?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.readManifest(uri) { r ->
            r.onSuccess { importConfirm = uri to it }.onFailure { importError = it.message }
        }
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        item {
            PageHeader(
                title = stringResource(R.string.nav_instances),
                subtitle = when (state.instances.size) {
                    0 -> "Keine Instanz installiert"
                    1 -> "1 Instanz"
                    else -> "${state.instances.size} Instanzen"
                },
            )
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Button(onClick = { showInstall = true }) {
                    Icon(AetherIcons.FolderAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.s))
                    Text("Neue Instanz")
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/gzip", "application/x-gzip", "application/octet-stream")) },
                    enabled = state.importOperation?.finished != false,
                ) {
                    Icon(AetherIcons.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.s))
                    Text("Sicherung importieren")
                }
            }
        }
        state.importOperation?.let { op ->
            item { OperationCard(op, onCancel = viewModel::cancelImport, onDismiss = viewModel::dismissImport) }
        }
        state.loadError?.let { error ->
            item { InlineMessage(stringResource(R.string.error_prefix, error)) }
        }
        if (state.instances.isEmpty()) {
            item {
                EmptyState(
                    icon = AetherIcons.Instances,
                    title = stringResource(R.string.home_no_instances),
                    text = "Eine Instanz ist ein vollständiges Arch-Linux-ARM-Dateisystem, das unter PRoot läuft. " +
                        "Der Download umfasst etwa 500 MB.",
                )
            }
        } else {
            item { SectionLabel("Installiert") }
            items(state.instances, key = { it.id }) { instance ->
                InstanceRow(
                    instance = instance,
                    activity = state.activity[instance.id],
                    selected = instance.id == selectedId,
                    onClick = { onOpenInstance(instance.id) },
                )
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

@Composable
private fun InstanceRow(instance: Instance, activity: InstanceActivity?, selected: Boolean, onClick: () -> Unit) {
    val tone = when {
        instance.state == InstanceState.BROKEN -> Tone.ATTENTION
        instance.state == InstanceState.INSTALLING -> Tone.BUSY
        activity?.status == InstanceStatus.RUNNING -> Tone.ACTIVE
        activity?.status in setOf(InstanceStatus.BUSY, InstanceStatus.STARTING, InstanceStatus.STOPPING) -> Tone.BUSY
        else -> Tone.IDLE
    }
    val status = when (instance.state) {
        InstanceState.READY -> activity?.let { statusLabel(it.status) } ?: "bereit"
        InstanceState.INSTALLING -> "wird installiert"
        InstanceState.BROKEN -> "beschädigt"
        else -> instance.state.name.lowercase()
    }
    Panel(
        modifier = Modifier.fillMaxWidth().then(
            if (selected) Modifier.border(1.dp, MaterialTheme.colorScheme.onSurface, MaterialTheme.shapes.large) else Modifier,
        ),
        onClick = onClick,
        onClickLabel = "Instanz ${instance.name} öffnen",
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            IconBadge(AetherIcons.Instances)
            Column(Modifier.weight(1f)) {
                Text(instance.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        Distributions.bySourceId(instance.sourceId)?.displayName ?: instance.sourceId,
                        instance.defaultUser,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(instance.id, style = AetherText.MonoSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                StatusChip(tone, status)
                if (activity != null && instance.state == InstanceState.READY) {
                    val parts = buildList {
                        if (activity.terminalSessions > 0) add("${activity.terminalSessions} Terminal")
                        if (activity.desktopActive) add("Desktop")
                        if (activity.processes.isNotEmpty()) add("${formatBytes(activity.memoryBytes)} RAM")
                    }
                    if (parts.isNotEmpty()) {
                        Text(parts.joinToString(" · "), style = AetherText.MonoSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Icon(AetherIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
