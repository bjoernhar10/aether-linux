package org.aetherlinux.ui.files

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date
import org.aetherlinux.instance.Instance
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.linux.InstanceManager.Companion.formatBytes
import org.aetherlinux.rootfs.GuestFileSystem
import org.aetherlinux.rootfs.GuestFileSystem.Entry
import org.aetherlinux.rootfs.GuestFileSystem.Type
import org.aetherlinux.ui.components.EmptyState
import org.aetherlinux.ui.components.IconBadge
import org.aetherlinux.ui.components.InlineMessage
import org.aetherlinux.ui.components.KeyValue
import org.aetherlinux.ui.components.Meter
import org.aetherlinux.ui.components.PageHeader
import org.aetherlinux.ui.components.Panel
import org.aetherlinux.ui.components.SectionLabel
import org.aetherlinux.ui.components.Tone
import org.aetherlinux.ui.components.focusRing
import org.aetherlinux.ui.theme.AetherIcons
import org.aetherlinux.ui.theme.AetherPalette
import org.aetherlinux.ui.theme.AetherPreview
import org.aetherlinux.ui.theme.AetherText
import org.aetherlinux.ui.theme.Spacing

/** Befehle der Dateiverwaltung (vom ViewModel bzw. von der Navigation erfüllt). */
class FilesActions(
    val onSelectInstance: (String) -> Unit = {},
    val onNavigate: (String) -> Unit = {},
    val onOpen: (Entry) -> Unit = {},
    val onSelect: (Entry) -> Unit = {},
    val onClearSelection: () -> Unit = {},
    val onUp: () -> Unit = {},
    val onBack: () -> Boolean = { false },
    val onRefresh: () -> Unit = {},
    val onToggleHidden: () -> Unit = {},
    val onCreateDirectory: (String) -> Unit = {},
    val onRename: (Entry, String) -> Unit = { _, _ -> },
    val onDelete: (Entry) -> Unit = {},
    val onChmod: (Entry, Int) -> Unit = { _, _ -> },
    val onImport: () -> Unit = {},
    val onExport: (Entry) -> Unit = {},
    val onTerminalHere: () -> Unit = {},
    val onCancelTransfer: () -> Unit = {},
    val onDismissTransfer: () -> Unit = {},
    val onDismissMessage: () -> Unit = {},
    val onCreateInstance: () -> Unit = {},
)

@Composable
fun FilesScreen(viewModel: FilesViewModel, onOpenTerminal: (Int) -> Unit, onCreateInstance: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var exportEntry by remember { mutableStateOf<Entry?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val entry = exportEntry
        if (uri != null && entry != null) viewModel.export(entry, uri)
        exportEntry = null
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) viewModel.import(uris)
    }
    // Zurück (Geste, Taste) geht im Dateisystem zurück, solange es einen Verlauf gibt.
    BackHandler(enabled = state.selected != null || state.canGoUp) {
        if (!viewModel.back()) viewModel.up()
    }
    FilesContent(
        state,
        FilesActions(
            onSelectInstance = viewModel::selectInstance,
            onNavigate = viewModel::navigate,
            onOpen = viewModel::open,
            onSelect = viewModel::select,
            onClearSelection = viewModel::clearSelection,
            onUp = viewModel::up,
            onBack = viewModel::back,
            onRefresh = viewModel::refresh,
            onToggleHidden = viewModel::toggleHidden,
            onCreateDirectory = viewModel::createDirectory,
            onRename = viewModel::rename,
            onDelete = viewModel::delete,
            onChmod = viewModel::chmod,
            onImport = { importLauncher.launch(arrayOf("*/*")) },
            onExport = { entry ->
                exportEntry = entry
                exportLauncher.launch(entry.name)
            },
            onTerminalHere = { viewModel.openTerminalHere(asRoot = false)?.let(onOpenTerminal) },
            onCancelTransfer = viewModel::cancelTransfer,
            onDismissTransfer = viewModel::dismissTransfer,
            onDismissMessage = viewModel::dismissMessage,
            onCreateInstance = onCreateInstance,
        ),
        modifier,
    )
}

/** Dialoge, die eine Aktion bestätigen oder einen Namen abfragen. */
private sealed interface FileDialog {
    data object NewFolder : FileDialog
    data class Rename(val entry: Entry) : FileDialog
    data class Delete(val entry: Entry) : FileDialog
    data class Permissions(val entry: Entry) : FileDialog
}

@Composable
fun FilesContent(state: FilesUiState, actions: FilesActions, modifier: Modifier = Modifier) {
    var dialog by remember { mutableStateOf<FileDialog?>(null) }
    val context = LocalContext.current
    val copyPath: (Entry) -> Unit = { e ->
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Pfad", e.path))
    }

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    event.key == Key.Backspace || (event.isAltPressed && event.key == Key.DirectionLeft) ->
                        actions.onBack() || run { actions.onUp(); state.canGoUp }
                    event.isAltPressed && event.key == Key.DirectionUp -> { actions.onUp(); true }
                    event.key == Key.F5 -> { actions.onRefresh(); true }
                    else -> false
                }
            },
    ) {
        val wide = maxWidth >= 900.dp
        val compact = maxWidth < 600.dp
        val horizontal = if (maxWidth >= 560.dp) Spacing.xxl else Spacing.l
        Column(Modifier.fillMaxSize().padding(horizontal = horizontal, vertical = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
            PageHeader(
                title = "Dateien",
                subtitle = if (state.instanceId == null) null else "${state.instanceName} · Linux-Dateisystem",
                actions = {
                    if (state.instances.size > 1) InstancePicker(state, actions.onSelectInstance)
                },
            )
            if (state.instanceId == null) {
                Panel(Modifier.fillMaxWidth()) {
                    EmptyState(
                        AetherIcons.Folder,
                        "Keine Linux-Instanz",
                        "Die Dateiverwaltung zeigt das Dateisystem einer installierten Instanz.",
                        action = { OutlinedButton(onClick = actions.onCreateInstance) { Text("Instanz anlegen") } },
                    )
                }
                return@Column
            }
            if (!state.ready) {
                InlineMessage("Die Instanz ist noch nicht installiert. Dateien sind nach der Installation verfügbar.", tone = Tone.IDLE)
                return@Column
            }
            Toolbar(state, actions, onNewFolder = { dialog = FileDialog.NewFolder }, compact = compact)
            if (state.locked) InlineMessage("Sicherung oder Wiederherstellung läuft – Dateien sind schreibgeschützt.", tone = Tone.BUSY)
            state.message?.let { msg ->
                InlineMessage(msg, action = { TextButton(onClick = actions.onDismissMessage) { Text("OK") } })
            }
            state.transfer?.let { TransferCard(it, actions) }

            val selected = state.selected
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
                if (wide || selected == null) {
                    FileList(
                        state,
                        actions,
                        onRename = { dialog = FileDialog.Rename(it) },
                        onDelete = { dialog = FileDialog.Delete(it) },
                        onPermissions = { dialog = FileDialog.Permissions(it) },
                        onCopyPath = copyPath,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                if (selected != null) {
                    DetailsPane(
                        selected,
                        state.writable,
                        actions,
                        onRename = { dialog = FileDialog.Rename(it) },
                        onDelete = { dialog = FileDialog.Delete(it) },
                        onPermissions = { dialog = FileDialog.Permissions(it) },
                        modifier = if (wide) Modifier.width(380.dp).fillMaxHeight() else Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }
    }

    when (val d = dialog) {
        null -> Unit
        FileDialog.NewFolder -> NameDialog("Neuer Ordner", "", "Anlegen", onDismiss = { dialog = null }) {
            dialog = null
            actions.onCreateDirectory(it)
        }
        is FileDialog.Rename -> NameDialog("Umbenennen", d.entry.name, "Umbenennen", onDismiss = { dialog = null }) {
            dialog = null
            actions.onRename(d.entry, it)
        }
        is FileDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            icon = { Icon(Icons.Outlined.Delete, null) },
            title = { Text("„${d.entry.name}“ löschen?") },
            text = {
                Text(
                    when {
                        d.entry.type == Type.SYMLINK -> "Nur die Verknüpfung wird gelöscht, nicht ihr Ziel (${d.entry.linkTarget})."
                        d.entry.type == Type.DIRECTORY -> "Der Ordner ${d.entry.path} und sein gesamter Inhalt werden endgültig gelöscht. Das kann nicht rückgängig gemacht werden."
                        else -> "${d.entry.path} wird endgültig gelöscht. Das kann nicht rückgängig gemacht werden."
                    },
                )
            },
            confirmButton = { TextButton(onClick = { dialog = null; actions.onDelete(d.entry) }) { Text("Endgültig löschen") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Abbrechen") } },
        )
        is FileDialog.Permissions -> PermissionsDialog(d.entry, onDismiss = { dialog = null }) { mode ->
            dialog = null
            actions.onChmod(d.entry, mode)
        }
    }
}

@Composable
private fun InstancePicker(state: FilesUiState, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(state.instanceName, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            state.instances.forEach { i ->
                DropdownMenuItem(text = { Text(i.name) }, enabled = i.state == InstanceState.READY, onClick = { open = false; onSelect(i.id) })
            }
        }
    }
}

@Composable
private fun Toolbar(state: FilesUiState, actions: FilesActions, onNewFolder: () -> Unit, compact: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            IconButton(onClick = actions.onUp, enabled = state.canGoUp, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Icon(AetherIcons.ArrowUp, contentDescription = "Übergeordneter Ordner (Alt+↑)")
            }
            Breadcrumbs(state.breadcrumbs, state.path, actions.onNavigate, Modifier.weight(1f))
            if (!compact) ToolbarActions(state, actions, onNewFolder)
        }
        if (compact) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                ToolbarActions(state, actions, onNewFolder)
            }
        }
    }
}

@Composable
private fun ToolbarActions(state: FilesUiState, actions: FilesActions, onNewFolder: () -> Unit) {
    IconToggleButton(checked = state.showHidden, onCheckedChange = { actions.onToggleHidden() }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
        Icon(AetherIcons.Eye, contentDescription = if (state.showHidden) "Versteckte Dateien ausblenden" else "Versteckte Dateien anzeigen", tint = if (state.showHidden) AetherPalette.TextPrimary else AetherPalette.TextTertiary)
    }
    IconButton(onClick = actions.onRefresh, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(Icons.Outlined.Refresh, contentDescription = "Aktualisieren (F5)") }
    IconButton(onClick = onNewFolder, enabled = state.writable, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(AetherIcons.FolderAdd, contentDescription = "Neuer Ordner") }
    IconButton(onClick = actions.onImport, enabled = state.writable && state.transfer?.finished != false, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
        Icon(AetherIcons.Upload, contentDescription = "Vom Gerät importieren")
    }
    IconButton(onClick = actions.onTerminalHere, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(AetherIcons.Terminal, contentDescription = "Terminal hier öffnen") }
}

@Composable
private fun Breadcrumbs(crumbs: List<Pair<String, String>>, current: String, onNavigate: (String) -> Unit, modifier: Modifier) {
    val scroll = rememberScrollState()
    LaunchedEffect(current) { scroll.scrollTo(scroll.maxValue) }
    Row(
        modifier
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .horizontalScroll(scroll)
            .padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { i, (label, path) ->
            if (i > 1) Text("/", style = AetherText.Mono, color = AetherPalette.TextTertiary)
            val last = i == crumbs.lastIndex
            Text(
                label,
                style = AetherText.Mono,
                color = if (last) AetherPalette.TextPrimary else AetherPalette.TextSecondary,
                maxLines = 1,
                modifier = Modifier
                    .clip(MaterialTheme.shapes.small)
                    .focusRing(MaterialTheme.shapes.small)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .combinedClickable(role = Role.Button, onClickLabel = "Öffnen", onClick = { onNavigate(path) })
                    .padding(horizontal = Spacing.s, vertical = Spacing.s),
            )
        }
    }
}

@Composable
private fun FileList(
    state: FilesUiState,
    actions: FilesActions,
    onRename: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
    onPermissions: (Entry) -> Unit,
    onCopyPath: (Entry) -> Unit,
    modifier: Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(state.path) { listState.scrollToItem(0) }
    Panel(modifier, padding = Spacing.xs) {
        when {
            state.error != null -> InlineMessage(state.error, Modifier.padding(Spacing.m), action = { TextButton(onClick = actions.onRefresh) { Text("Erneut") } })
            state.entries.isEmpty() && !state.loading -> EmptyState(AetherIcons.Folder, "Leerer Ordner", if (state.showHidden) "Dieser Ordner enthält keine Einträge." else "Keine sichtbaren Einträge. Versteckte Dateien lassen sich einblenden.")
            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(state.entries, key = { it.path }) { entry ->
                    FileRow(
                        entry,
                        selected = state.selected?.entry?.path == entry.path,
                        writable = state.writable,
                        actions = actions,
                        onRename = onRename,
                        onDelete = onDelete,
                        onPermissions = onPermissions,
                        onCopyPath = onCopyPath,
                    )
                }
            }
        }
    }
}

fun Entry.icon(): ImageVector = when {
    type == Type.DIRECTORY -> AetherIcons.Folder
    type == Type.SYMLINK && targetType == Type.DIRECTORY -> AetherIcons.Folder
    type == Type.SYMLINK && targetType == null -> AetherIcons.Link
    type == Type.OTHER -> AetherIcons.Special
    name.substringAfterLast('.', "").lowercase() in TEXT_EXTENSIONS || name.startsWith(".") -> AetherIcons.FileText
    else -> AetherIcons.File
}

private val TEXT_EXTENSIONS = setOf("txt", "md", "conf", "cfg", "ini", "sh", "py", "kt", "c", "h", "rs", "js", "ts", "json", "toml", "yaml", "yml", "xml", "html", "css", "log", "service")

fun Entry.typeLabel(): String = when (type) {
    Type.DIRECTORY -> "Ordner"
    Type.FILE -> "Datei"
    Type.SYMLINK -> when (targetType) {
        Type.DIRECTORY -> "Verknüpfung auf Ordner"
        Type.FILE -> "Verknüpfung auf Datei"
        null -> "Verknüpfung (Ziel fehlt)"
        else -> "Verknüpfung"
    }
    Type.OTHER -> "Sonderdatei (Socket, FIFO oder Gerät)"
}

private val dateFormat: DateFormat get() = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    entry: Entry,
    selected: Boolean,
    writable: Boolean,
    actions: FilesActions,
    onRename: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
    onPermissions: (Entry) -> Unit,
    onCopyPath: (Entry) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.medium
    Box(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(shape)
                .background(if (selected) AetherPalette.Surface3 else AetherPalette.Surface1)
                .focusRing(shape)
                .pointerHoverIcon(PointerIcon.Hand)
                // Rechtsklick (Maus/Trackpad) öffnet das Kontextmenü.
                .pointerInput(entry.path) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                event.changes.forEach { it.consume() }
                                menu = true
                            }
                        }
                    }
                }
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.Delete -> { if (writable) onDelete(entry); writable }
                        Key.F2 -> { if (writable) onRename(entry); writable }
                        Key.Menu -> { menu = true; true }
                        Key.Spacebar -> { actions.onSelect(entry); true }
                        else -> false
                    }
                }
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = if (entry.isDirectoryLike) "Öffnen" else "Details",
                    onLongClickLabel = "Menü",
                    onLongClick = { menu = true },
                    onClick = { actions.onOpen(entry) },
                )
                .padding(horizontal = Spacing.m, vertical = Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            IconBadge(entry.icon(), size = 36.dp)
            Column(Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    buildString {
                        append(entry.permissions)
                        if (entry.type == Type.FILE || entry.targetType == Type.FILE) append("  ").append(formatBytes(entry.sizeBytes))
                        append("  ").append(dateFormat.format(Date(entry.modifiedMillis)))
                        if (entry.type == Type.SYMLINK) append("  → ").append(entry.linkTarget)
                    },
                    style = AetherText.MonoSmall,
                    color = AetherPalette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (entry.isDirectoryLike) Icon(AetherIcons.ChevronRight, null, Modifier.size(18.dp), tint = AetherPalette.TextTertiary)
            IconButton(onClick = { menu = true }, modifier = Modifier.size(40.dp).pointerHoverIcon(PointerIcon.Hand)) {
                Icon(Icons.Outlined.MoreVert, contentDescription = "Aktionen für ${entry.name}", tint = AetherPalette.TextSecondary)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(if (entry.isDirectoryLike) "Öffnen" else "Details") }, onClick = { menu = false; actions.onOpen(entry) })
            if (!entry.isDirectoryLike) DropdownMenuItem(text = { Text("Exportieren …") }, leadingIcon = { Icon(AetherIcons.Download, null) }, enabled = entry.targetType != null || entry.type == Type.FILE, onClick = { menu = false; actions.onExport(entry) })
            DropdownMenuItem(text = { Text("Umbenennen") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) }, trailingIcon = { Text("F2", style = AetherText.MonoSmall) }, enabled = writable, onClick = { menu = false; onRename(entry) })
            DropdownMenuItem(text = { Text("Rechte …") }, enabled = writable && entry.type != Type.SYMLINK, onClick = { menu = false; onPermissions(entry) })
            DropdownMenuItem(text = { Text("Pfad kopieren") }, leadingIcon = { Icon(AetherIcons.Copy, null) }, onClick = { menu = false; onCopyPath(entry) })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DropdownMenuItem(text = { Text("Löschen …") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) }, trailingIcon = { Text("Entf", style = AetherText.MonoSmall) }, enabled = writable, onClick = { menu = false; onDelete(entry) })
        }
    }
}

@Composable
private fun DetailsPane(
    preview: FilePreview,
    writable: Boolean,
    actions: FilesActions,
    onRename: (Entry) -> Unit,
    onDelete: (Entry) -> Unit,
    onPermissions: (Entry) -> Unit,
    modifier: Modifier,
) {
    val entry = preview.entry
    Panel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            IconBadge(entry.icon(), size = 44.dp)
            Column(Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(entry.typeLabel(), style = MaterialTheme.typography.bodySmall, color = AetherPalette.TextSecondary)
            }
            IconButton(onClick = actions.onClearSelection, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Icon(Icons.Outlined.Close, contentDescription = "Details schließen") }
        }
        KeyValue("Pfad", entry.path, mono = true)
        if (entry.type == Type.SYMLINK) KeyValue("Ziel", entry.linkTarget ?: "?", mono = true)
        if (entry.type == Type.FILE || entry.targetType == Type.FILE) KeyValue("Größe", formatBytes(entry.sizeBytes) + if (entry.sizeBytes >= 1024) " (${entry.sizeBytes} B)" else "")
        if (entry.type != Type.SYMLINK) KeyValue("Rechte", "${entry.permissions}  ${GuestFileSystem.octal(entry.mode)}", mono = true)
        KeyValue("Geändert", dateFormat.format(Date(entry.modifiedMillis)))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            if (!entry.isDirectoryLike && (entry.type == Type.FILE || entry.targetType == Type.FILE)) {
                OutlinedButton(onClick = { actions.onExport(entry) }) { Icon(AetherIcons.Download, null, Modifier.size(18.dp)); Text("Exportieren", Modifier.padding(start = Spacing.s)) }
            }
            OutlinedButton(onClick = { onRename(entry) }, enabled = writable) { Text("Umbenennen") }
            if (entry.type != Type.SYMLINK) OutlinedButton(onClick = { onPermissions(entry) }, enabled = writable) { Text("Rechte") }
            OutlinedButton(onClick = { onDelete(entry) }, enabled = writable) { Text("Löschen") }
        }
        val text = preview.text
        when {
            preview.loading -> Text("Lade Vorschau …", color = AetherPalette.TextSecondary)
            preview.error != null -> InlineMessage(preview.error)
            text != null && text.binary -> Text("Binärdatei – keine Textvorschau.", style = MaterialTheme.typography.bodyMedium, color = AetherPalette.TextSecondary)
            text != null -> {
                SectionLabel(if (text.truncated) "Vorschau (gekürzt)" else "Vorschau")
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .clip(MaterialTheme.shapes.medium)
                        .background(AetherPalette.Black)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                        .padding(Spacing.m),
                ) {
                    SelectionContainer { Text(text.text.ifEmpty { "(leer)" }, style = AetherText.MonoSmall, softWrap = false) }
                }
            }
        }
    }
}

@Composable
private fun TransferCard(transfer: Transfer, actions: FilesActions) {
    Panel(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Column(Modifier.weight(1f)) {
                Text(transfer.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    transfer.error ?: (formatBytes(transfer.bytes) + (transfer.totalBytes?.let { " von ${formatBytes(it)}" } ?: "")),
                    style = MaterialTheme.typography.bodySmall,
                    color = AetherPalette.TextSecondary,
                )
            }
            if (transfer.finished) TextButton(onClick = actions.onDismissTransfer) { Text("OK") }
            else TextButton(onClick = actions.onCancelTransfer) { Text("Abbrechen") }
        }
        val total = transfer.totalBytes
        if (!transfer.finished && total != null && total > 0) Meter(transfer.bytes.toFloat() / total)
    }
}

@Composable
private fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val valid = name.isNotBlank() && '/' !in name && name.trim() != "." && name.trim() != ".."
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name,
                { name = it },
                label = { Text("Name") },
                singleLine = true,
                isError = name.isNotEmpty() && !valid,
                supportingText = { if (name.isNotEmpty() && !valid) Text("Kein „/“, nicht „.“ oder „..“") },
                modifier = Modifier.focusRequester(focus).onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && valid) { onConfirm(name); true } else false
                },
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = valid && name != initial) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun PermissionsDialog(entry: Entry, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var mode by remember { mutableIntStateOf(entry.mode and 0b111_111_111) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rechte von „${entry.name}“") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Row { Box(Modifier.width(88.dp)); listOf("Lesen", "Schreiben", "Ausführen").forEach { Text(it, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(84.dp)) } }
                listOf("Eigentümer", "Gruppe", "Andere").forEachIndexed { row, label ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, modifier = Modifier.width(88.dp))
                        (0 until 3).forEach { col ->
                            val bit = 0b100_000_000 shr (row * 3 + col)
                            Box(Modifier.width(84.dp)) {
                                Checkbox(
                                    checked = mode and bit != 0,
                                    onCheckedChange = { on -> mode = if (on) mode or bit else mode and bit.inv() },
                                    modifier = Modifier.semantics { contentDescription = "$label ${listOf("Lesen", "Schreiben", "Ausführen")[col]}" },
                                )
                            }
                        }
                    }
                }
                Text("${GuestFileSystem.permissionString(entry.type, mode)}  ${GuestFileSystem.octal(mode)}", style = AetherText.Mono)
                Text("Eigentümer zeigt PRoot im Gast an; auf Android gehören alle Dateien der App.", style = MaterialTheme.typography.bodySmall, color = AetherPalette.TextSecondary)
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(mode) }, enabled = mode != (entry.mode and 0b111_111_111)) { Text("Übernehmen") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

// ---------------------------------------------------------------- Vorschauen

private const val T = 1_765_900_000_000L

internal val PreviewFilesState = FilesUiState(
    instances = listOf(Instance("arch-1", "Arch Linux ARM", "archlinuxarm-aarch64", T, InstanceState.READY, "aether")),
    instanceId = "arch-1",
    instanceName = "Arch Linux ARM",
    ready = true,
    path = "/home/aether",
    breadcrumbs = listOf("/" to "/", "home" to "/home", "aether" to "/home/aether"),
    entries = listOf(
        Entry("Projekte", "/home/aether/Projekte", Type.DIRECTORY, 0, T, 0b111_101_101),
        Entry("Downloads", "/home/aether/Downloads", Type.DIRECTORY, 0, T, 0b111_101_101),
        Entry("config", "/home/aether/config", Type.SYMLINK, 0, T, 0b111_111_111, ".config", Type.DIRECTORY),
        Entry("notizen.md", "/home/aether/notizen.md", Type.FILE, 4_812, T, 0b110_100_100),
        Entry("build.sh", "/home/aether/build.sh", Type.FILE, 912, T, 0b111_101_101),
        Entry("archiv.tar.zst", "/home/aether/archiv.tar.zst", Type.FILE, 48_221_331, T, 0b110_100_100),
        Entry("alt", "/home/aether/alt", Type.SYMLINK, 0, T, 0b111_111_111, "/opt/fehlt", null),
    ),
    selected = FilePreview(
        Entry("notizen.md", "/home/aether/notizen.md", Type.FILE, 4_812, T, 0b110_100_100),
        GuestFileSystem.TextPreview("# Notizen\n\n- pacman -Syu\n- makepkg -si\n", truncated = false, binary = false, sizeBytes = 4_812),
    ),
)

@Preview(name = "Dateien – Tablet", widthDp = 1100, heightDp = 760)
@Composable
internal fun FilesWidePreview() = AetherPreview { FilesContent(PreviewFilesState, FilesActions()) }

@Preview(name = "Dateien – Telefon", widthDp = 400, heightDp = 820)
@Composable
internal fun FilesCompactPreview() = AetherPreview { FilesContent(PreviewFilesState.copy(selected = null), FilesActions()) }
