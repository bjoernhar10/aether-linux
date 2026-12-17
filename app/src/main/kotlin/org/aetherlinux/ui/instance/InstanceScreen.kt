package org.aetherlinux.ui.instance

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import org.aetherlinux.ui.components.PageHeader
import org.aetherlinux.ui.components.Panel
import org.aetherlinux.ui.components.SectionLabel
import org.aetherlinux.ui.theme.Spacing
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import org.aetherlinux.ui.components.AetherCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import org.aetherlinux.R
import org.aetherlinux.backup.BackupManifest
import org.aetherlinux.backup.BackupNaming
import org.aetherlinux.backup.BackupProgress
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.linux.BackupEntry
import org.aetherlinux.linux.InstanceActivity
import org.aetherlinux.linux.InstanceManager.Companion.formatBytes
import org.aetherlinux.linux.InstanceOperation
import org.aetherlinux.linux.InstanceStatus
import org.aetherlinux.rootfs.Distributions
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.linux.RuntimeSelfTest
import org.aetherlinux.ui.components.StatusCard

/** Bestätigung einer folgenreichen Aktion. */
private data class Confirmation(
    val title: String,
    val text: String,
    val confirmLabel: String,
    val action: () -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InstanceScreen(
    viewModel: InstanceViewModel,
    onOpenTerminal: (Int) -> Unit,
    /** Wechselt zum Desktop-Tab und startet KDE Plasma für diese Instanz. */
    onStartDesktop: (String) -> Unit,
    /** `null` in der zweispaltigen Ansicht (Liste steht daneben). */
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Nach dem Löschen (die Instanz existiert nicht mehr). */
    onDeleted: () -> Unit = { onBack?.invoke() },
    /** Öffnet den Einrichtungsassistenten für diese Instanz (Fortschritt, Protokoll, Zurücksetzen). */
    onOpenSetup: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val instance = state.instance
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    var addUser by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var editConfig by remember { mutableStateOf(false) }
    var chooseShell by remember { mutableStateOf<List<GuestUser>?>(null) }
    var pendingExport by remember { mutableStateOf<BackupEntry?>(null) }
    var manifestError by remember { mutableStateOf<String?>(null) }
    var showProcesses by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val activity = state.activity
    val ready = instance?.state == InstanceState.READY

    val runningNote = runningNote(activity, state.sessions.size)

    // Speicher automatisch einmal ermitteln; nach jeder Sicherungsoperation die Liste neu laden.
    LaunchedEffect(ready) { if (ready) viewModel.refreshStorage() }
    LaunchedEffect(state.operation?.finished) { if (state.operation?.finished == true) viewModel.refreshBackups() }

    val exportInstance = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupNaming.MIME_TYPE)) { uri ->
        if (uri != null) viewModel.exportInstance(uri)
    }
    val exportBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupNaming.MIME_TYPE)) { uri ->
        val backup = pendingExport
        pendingExport = null
        if (uri != null && backup != null) viewModel.exportBackup(backup, uri)
    }
    val restoreExternal = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.readManifest(uri) { result ->
            result.onSuccess { m ->
                confirm = Confirmation(
                    "Aus Datei wiederherstellen?",
                    restoreText(m, instance?.name.orEmpty(), runningNote),
                    "Wiederherstellen",
                ) { viewModel.restore(uri) }
            }.onFailure { manifestError = it.message }
        }
    }

    LazyColumn(modifier, contentPadding = PaddingValues(Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        item {
            PageHeader(
                title = instance?.name ?: "…",
                subtitle = "${instance?.id} · ${stateLabel(instance?.state)}" + if (ready) " · ${statusLabel(activity.status)}" else "",
                navigation = onBack?.let { back ->
                    {
                        IconButton(onClick = back) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
                        }
                    }
                },
                actions = {
                    if (instance != null) TextButton(onClick = { rename = true }, enabled = !state.busy) { Text("Umbenennen") }
                },
            )
        }
        state.message?.let { msg ->
            item { StatusCard(CheckStatus.INFO, msg, ""); TextButton(onClick = viewModel::dismissMessage) { Text("OK") } }
        }
        state.operation?.let { op -> item { OperationCard(op, viewModel::cancelOperation, viewModel::dismissOperation) } }

        val progress = state.progress
        if (instance?.state == InstanceState.INSTALLING && state.operation == null || (progress != null && !progress.finished)) {
            item {
                AetherCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(progress?.phase ?: "…", style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth())
                        val fraction = progress?.fraction
                        if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(progress?.detail.orEmpty(), style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = viewModel::cancelInstall) { Text(stringResource(R.string.cancel)) }
                            TextButton(onClick = onOpenSetup) { Text("Details im Assistenten") }
                        }
                    }
                }
            }
        }
        if (instance?.state == InstanceState.BROKEN || progress?.error != null) {
            item {
                StatusCard(CheckStatus.FAIL, "Installation unvollständig", instance?.lastError ?: progress?.error.orEmpty())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = viewModel::retryInstall) { Text(stringResource(R.string.instance_retry)) }
                    OutlinedButton(onClick = onOpenSetup) { Text("Im Assistenten öffnen") }
                }
            }
        }

        if (ready && instance != null) {
            // --- System und Status
            item {
                Section("System") {
                    val system = state.system
                    val distribution = system?.distribution ?: Distributions.bySourceId(instance.sourceId)
                    InfoLine("Distribution", system?.title ?: distribution?.displayName ?: "unbekannt")
                    InfoLine("Architektur", system?.architecture ?: "unbekannt")
                    InfoLine("Quelle", instance.sourceId)
                    InfoLine("Angelegt", DateFormat.getDateTimeInstance().format(Date(instance.createdAtMillis)))
                    InfoLine("Hostname", instance.config.hostname)
                    InfoLine("Gast-Server", if (instance.config.lanServers) "im lokalen Netz erreichbar" else "nur lokal (127.0.0.1)")
                    InfoLine("Status", statusLabel(activity.status))
                    InfoLine(
                        "Speicher (RAM)",
                        if (activity.processes.isEmpty()) "–" else
                            "${formatBytes(activity.memoryBytes)} in ${activity.processCount} Prozessen" +
                                if (activity.processes.all { it.memoryIsPss }) " (PSS)" else " (teilweise RSS)",
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val stopped = activity.status == InstanceStatus.STOPPED
                        Button(onClick = viewModel::start, enabled = stopped && !state.busy) { Text("Starten") }
                        OutlinedButton(
                            onClick = {
                                if (runningNote.isEmpty()) viewModel.stop()
                                else confirm = Confirmation("Instanz stoppen?", "$runningNote\n\nUngespeicherte Daten in diesen Programmen gehen verloren.", "Stoppen", viewModel::stop)
                            },
                            enabled = !stopped && !state.busy,
                        ) { Text("Stoppen") }
                        OutlinedButton(
                            onClick = {
                                confirm = Confirmation(
                                    "Instanz neu starten?",
                                    (runningNote.ifEmpty { "Keine laufenden Programme." }) + "\n\nDanach wird die Instanz neu vorbereitet und der Autostart ausgeführt.",
                                    "Neu starten",
                                    viewModel::restart,
                                )
                            },
                            enabled = !stopped && !state.busy,
                        ) { Text("Neu starten") }
                        TextButton(onClick = { editConfig = true }, enabled = !state.busy) { Text("Konfiguration …") }
                    }
                    Text(
                        "Starten bereitet die Instanz vor (DNS, Hostname, Umgebung) und führt das Autostart-Skript aus. " +
                            "Es gibt kein Init-System: Dienste laufen nur, wenn sie im Autostart oder in einem Terminal gestartet werden.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (state.autostartLog.isNotEmpty()) {
                        Text("Autostart" + if (activity.autostartActive) " (läuft)" else "", style = MaterialTheme.typography.labelLarge)
                        SelectionContainer {
                            Text(state.autostartLog.takeLast(12).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            // --- Terminal und Desktop
            item {
                Section("Terminal und Desktop") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.openTerminal(GuestUser.ROOT, "root")?.let(onOpenTerminal) }, enabled = !state.busy) {
                            Text(stringResource(R.string.instance_terminal_root))
                        }
                        state.users.forEach { user ->
                            Button(onClick = { viewModel.openTerminal(user, user.name)?.let(onOpenTerminal) }, enabled = !state.busy) {
                                Text(stringResource(R.string.instance_terminal_user, user.name))
                            }
                        }
                        if (activity.desktopActive) {
                            OutlinedButton(onClick = {
                                confirm = Confirmation(
                                    "KDE Plasma stoppen?",
                                    "Alle Programme der Desktop-Sitzung werden beendet. Ungespeicherte Daten gehen verloren.",
                                    "Stoppen",
                                    viewModel::stopDesktop,
                                )
                            }) { Text("KDE Plasma stoppen") }
                        } else {
                            OutlinedButton(onClick = { onStartDesktop(instance.id) }, enabled = !state.busy) { Text("KDE Plasma starten") }
                        }
                    }
                }
            }

            // --- Laufende Sitzungen und Prozesse
            item {
                Section("Laufende Sitzungen") {
                    if (state.sessions.isEmpty() && !activity.desktopActive && !activity.autostartActive) Text("Keine Sitzungen.")
                    if (activity.desktopActive) InfoLine("Desktop", "KDE Plasma (VNC, lokal)")
                    if (activity.autostartActive) InfoLine("Autostart", "läuft")
                    state.sessions.forEach { session ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Terminal ${session.id}: ${session.label} (${session.userName})" + if (session.isRunning) "" else " – beendet", modifier = Modifier.weight(1f))
                            TextButton(onClick = { onOpenTerminal(session.id) }) { Text("Öffnen") }
                            TextButton(onClick = {
                                if (!session.isRunning) viewModel.closeSession(session)
                                else confirm = Confirmation("Terminal beenden?", "Die Shell und alle darin gestarteten Programme werden beendet.", "Beenden") { viewModel.closeSession(session) }
                            }) { Text("Beenden") }
                        }
                    }
                    if (activity.processes.isNotEmpty()) {
                        TextButton(onClick = { showProcesses = !showProcesses }) {
                            Text((if (showProcesses) "Prozesse ausblenden" else "Prozesse anzeigen") + " (${activity.processCount})")
                        }
                        if (showProcesses) {
                            SelectionContainer {
                                Text(
                                    activity.processes.filterNot { it.isTracer }.sortedByDescending { it.memoryBytes }.take(40).joinToString("\n") { p ->
                                        "%6d  %9s  %s".format(p.pid, formatBytes(p.memoryBytes), p.command.ifEmpty { p.name }.take(80))
                                    },
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }

            // --- Speicher
            item {
                Section("Speicherplatz") {
                    val s = state.storage
                    when {
                        state.storageLoading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        s != null -> {
                            InfoLine("RootFS", "${formatBytes(s.rootfs.bytes)} · ${s.rootfs.files} Dateien, ${s.rootfs.directories} Verzeichnisse, ${s.rootfs.symlinks} Symlinks")
                            InfoLine("Interne Sicherungen", formatBytes(s.backupsBytes))
                            InfoLine("Frei auf dem Gerät", formatBytes(s.freeBytes))
                        }
                        else -> Text("Nicht ermittelt.")
                    }
                    TextButton(onClick = viewModel::refreshStorage, enabled = !state.storageLoading) { Text("Neu berechnen") }
                }
            }

            // --- Sicherungen
            item {
                Section("Sicherungen") {
                    Text(
                        "Sicherungen enthalten das komplette RootFS (Dateirechte, Symlinks, Zeitstempel) und die Konfiguration, " +
                            "gzip-komprimiert mit SHA-256-Prüfsumme. Laufende Prozesse der Instanz werden vorher beendet.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (runningNote.isEmpty()) viewModel.createBackup()
                            else confirm = Confirmation("Sicherung erstellen?", "$runningNote\n\nSie werden vor der Sicherung beendet.", "Beenden und sichern", viewModel::createBackup)
                        }, enabled = !state.busy) { Text("Sicherung erstellen") }
                        OutlinedButton(onClick = {
                            val launch = { exportInstance.launch(viewModel.suggestedExportName()) }
                            if (runningNote.isEmpty()) launch()
                            else confirm = Confirmation("Instanz exportieren?", "$runningNote\n\nSie werden vor dem Export beendet.", "Datei wählen", launch)
                        }, enabled = !state.busy) { Text("Exportieren …") }
                        OutlinedButton(onClick = { restoreExternal.launch(arrayOf("application/gzip", "application/x-gzip", "application/octet-stream")) }, enabled = !state.busy) {
                            Text("Aus Datei wiederherstellen …")
                        }
                    }
                    if (state.backups.isEmpty()) Text("Keine internen Sicherungen.", style = MaterialTheme.typography.bodySmall)
                    state.backups.forEach { backup ->
                        AetherCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(backup.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${DateFormat.getDateTimeInstance().format(Date(backup.modifiedMillis))} · ${formatBytes(backup.sizeBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(onClick = {
                                        viewModel.readManifest(backup) { result ->
                                            result.onSuccess { m ->
                                                confirm = Confirmation("Sicherung wiederherstellen?", restoreText(m, instance.name, runningNote), "Wiederherstellen") { viewModel.restore(backup) }
                                            }.onFailure { manifestError = it.message }
                                        }
                                    }, enabled = !state.busy) { Text("Wiederherstellen") }
                                    TextButton(onClick = { viewModel.verifyBackup(backup) }, enabled = !state.busy) { Text("Prüfen") }
                                    TextButton(onClick = { pendingExport = backup; exportBackup.launch(backup.name) }, enabled = !state.busy) { Text("Exportieren …") }
                                    TextButton(onClick = {
                                        confirm = Confirmation("Sicherung löschen?", "${backup.name} (${formatBytes(backup.sizeBytes)}) wird endgültig gelöscht.", "Löschen") { viewModel.deleteBackup(backup) }
                                    }, enabled = !state.busy) { Text("Löschen") }
                                }
                            }
                        }
                    }
                }
            }

            // --- Werkzeuge
            item {
                Section("Werkzeuge") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.upgrade()?.let(onOpenTerminal) }, enabled = !state.busy) { Text(stringResource(R.string.instance_upgrade)) }
                        OutlinedButton(onClick = { viewModel.installTerminalTools()?.let(onOpenTerminal) }, enabled = !state.busy) { Text(stringResource(R.string.instance_terminal_tools)) }
                        OutlinedButton(onClick = { viewModel.installDevTools()?.let(onOpenTerminal) }, enabled = !state.busy) { Text(stringResource(R.string.instance_devtools)) }
                        OutlinedButton(onClick = { chooseShell = viewModel.shellUsers() }, enabled = !state.busy) { Text(stringResource(R.string.instance_default_shell)) }
                        OutlinedButton(onClick = { addUser = true }, enabled = !state.busy) { Text(stringResource(R.string.instance_add_user)) }
                        OutlinedButton(onClick = viewModel::runSelfTest, enabled = !state.selfTestRunning && !state.busy) { Text(stringResource(R.string.instance_selftest)) }
                    }
                }
            }
            item { StatusCard(CheckStatus.INFO, "Grenzen von PRoot", stringResource(R.string.instance_limits)) }
        }
        if (state.selfTest.isNotEmpty() || state.selfTestRunning) {
            item {
                Text(stringResource(R.string.instance_selftest), style = MaterialTheme.typography.titleMedium)
                if (state.selfTestRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            items(state.selfTest) { r ->
                StatusCard(
                    if (r.outcome == RuntimeSelfTest.Outcome.PASS) CheckStatus.PASS else CheckStatus.FAIL,
                    r.check.title,
                    r.output.lines().take(8).joinToString("\n"),
                )
            }
            if (!state.selfTestRunning) item {
                OutlinedButton(onClick = {
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, viewModel.selfTestReport()), null))
                }) { Text("Bericht teilen") }
            }
        }
        if (progress != null && progress.log.isNotEmpty()) {
            item {
                Text("Protokoll", style = MaterialTheme.typography.titleMedium)
                SelectionContainer {
                    Text(progress.log.takeLast(60).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            OutlinedButton(onClick = {
                val backups = state.backups.size
                confirm = Confirmation(
                    "Instanz „${instance?.name}“ löschen?",
                    buildString {
                        append("Das RootFS mit allen Dateien wird endgültig gelöscht")
                        if (backups > 0) append(", ebenso $backups interne Sicherung(en) – exportiere sie vorher, wenn du sie behalten willst")
                        append('.')
                        if (runningNote.isNotEmpty()) append("\n\n$runningNote")
                    },
                    stringResource(context, R.string.instance_delete),
                ) { viewModel.delete(onDeleted) }
            }, enabled = state.operation?.finished != false) { Text(stringResource(R.string.instance_delete)) }
        }
    }

    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(c.title) },
            text = { Text(c.text) },
            confirmButton = { TextButton(onClick = { confirm = null; c.action() }) { Text(c.confirmLabel) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    manifestError?.let { err ->
        AlertDialog(
            onDismissRequest = { manifestError = null },
            title = { Text("Sicherung kann nicht gelesen werden") },
            text = { Text(err) },
            confirmButton = { TextButton(onClick = { manifestError = null }) { Text("OK") } },
        )
    }
    if (rename && instance != null) {
        RenameDialog(instance.name, onDismiss = { rename = false }) { name, onErrors ->
            viewModel.rename(name) { errors -> if (errors.isEmpty()) rename = false else onErrors(errors) }
        }
    }
    if (editConfig && instance != null) {
        ConfigDialog(instance.config, onDismiss = { editConfig = false }) { config, onErrors ->
            viewModel.updateConfig(config) { errors -> if (errors.isEmpty()) editConfig = false else onErrors(errors) }
        }
    }
    chooseShell?.let { users ->
        AlertDialog(
            onDismissRequest = { chooseShell = null },
            confirmButton = { TextButton(onClick = { chooseShell = null }) { Text(stringResource(R.string.cancel)) } },
            title = { Text(stringResource(R.string.instance_default_shell_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.instance_default_shell_text), style = MaterialTheme.typography.bodySmall)
                    users.forEach { user ->
                        val current = GuestUsers.LoginShell.of(user.shell)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(user.name, modifier = Modifier.padding(end = 8.dp))
                            GuestUsers.LoginShell.entries.forEach { shell ->
                                FilterChip(
                                    selected = shell == current,
                                    onClick = {
                                        chooseShell = null
                                        if (shell != current) viewModel.changeShell(user, shell)?.let(onOpenTerminal)
                                    },
                                    label = { Text(shell.title) },
                                )
                            }
                        }
                    }
                }
            },
        )
    }
    if (addUser) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addUser = false },
            title = { Text(stringResource(R.string.instance_add_user)) },
            text = { OutlinedTextField(name, { name = it.lowercase().trim() }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { addUser = false; viewModel.addUser(name) }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { addUser = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun stringResource(context: android.content.Context, id: Int): String = context.getString(id)

/** Beschreibung dessen, was beim Stoppen beendet wird (leer, wenn nichts läuft). */
private fun runningNote(activity: InstanceActivity, sessions: Int): String {
    val parts = buildList {
        if (sessions > 0) add("$sessions Terminal-Sitzung(en)")
        if (activity.desktopActive) add("die Desktop-Sitzung (KDE Plasma)")
        if (activity.autostartActive) add("das Autostart-Skript")
        val other = activity.processCount
        if (other > 0) add("insgesamt $other Linux-Prozess(e)")
    }
    return if (parts.isEmpty()) "" else "In dieser Instanz laufen: ${parts.joinToString(", ")}."
}

private fun restoreText(m: BackupManifest, target: String, runningNote: String): String = buildString {
    append("Das aktuelle RootFS von „$target“ wird durch die Sicherung ersetzt. Alle Änderungen seit der Sicherung gehen verloren.\n\n")
    append("Sicherung: „${m.instance.name}“ (${m.instance.id}), ")
    append(DateFormat.getDateTimeInstance().format(Date(m.createdAtMillis)))
    append(", ${m.entries} Einträge, ${formatBytes(m.contentBytes)}")
    m.instance.distribution?.let { d -> append(", ${Distributions.byId(d)?.displayName ?: d}") }
    m.instance.architecture?.let { append(" ($it)") }
    append(".\n\nDie Sicherung wird zuerst vollständig geprüft und in ein separates Verzeichnis entpackt; ")
    append("das bisherige RootFS wird erst nach erfolgreicher Prüfung ersetzt. Dafür wird freier Speicher in Größe der Sicherung benötigt.")
    if (runningNote.isNotEmpty()) append("\n\n$runningNote Sie werden vorher beendet.")
}

private fun stateLabel(state: InstanceState?): String = when (state) {
    InstanceState.NOT_INSTALLED -> "nicht installiert"
    InstanceState.INSTALLING -> "wird installiert"
    InstanceState.READY -> "installiert"
    InstanceState.BROKEN -> "fehlerhaft"
    null -> "…"
}

fun statusLabel(status: InstanceStatus): String = when (status) {
    InstanceStatus.STOPPED -> "gestoppt"
    InstanceStatus.STARTING -> "startet …"
    InstanceStatus.RUNNING -> "läuft"
    InstanceStatus.STOPPING -> "wird gestoppt …"
    InstanceStatus.BUSY -> "Sicherung/Wiederherstellung"
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Panel(Modifier.fillMaxWidth()) {
        SectionLabel(title)
        content()
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(0.35f))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.65f))
    }
}

@Composable
fun OperationCard(op: InstanceOperation, onCancel: () -> Unit, onDismiss: () -> Unit) {
    AetherCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(op.title, style = MaterialTheme.typography.titleMedium)
            val p = op.progress
            when {
                op.error != null -> Text(op.error, color = MaterialTheme.colorScheme.error)
                op.result != null -> Text(op.result)
                p != null -> {
                    Text(phaseLabel(p.phase), style = MaterialTheme.typography.bodyMedium)
                    val f = p.fraction
                    if (f != null && p.phase != BackupProgress.Phase.STOPPING) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (p.bytesTotal > 0 || p.entriesTotal > 0) {
                        Text(
                            "${formatBytes(p.bytesDone)} / ${formatBytes(p.bytesTotal)}" + if (p.entriesTotal > 0) " · ${p.entriesDone} / ${p.entriesTotal} Einträge" else "",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            if (op.finished) {
                AssistChip(onClick = onDismiss, label = { Text("Schließen") })
            } else if (p?.phase != BackupProgress.Phase.SWAPPING) {
                OutlinedButton(onClick = onCancel) { Text("Abbrechen") }
            }
        }
    }
}

private fun phaseLabel(phase: BackupProgress.Phase): String = when (phase) {
    BackupProgress.Phase.PREPARING -> "Vorbereitung …"
    BackupProgress.Phase.STOPPING -> "Laufende Prozesse werden beendet …"
    BackupProgress.Phase.SCANNING -> "Dateien werden gezählt …"
    BackupProgress.Phase.WRITING -> "Schreiben …"
    BackupProgress.Phase.READING -> "Lesen, prüfen und entpacken …"
    BackupProgress.Phase.VERIFYING -> "Integrität wird geprüft …"
    BackupProgress.Phase.SWAPPING -> "RootFS wird ersetzt …"
}
