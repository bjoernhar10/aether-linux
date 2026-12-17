package org.aetherlinux.ui.terminal

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.IconToggleButton
import org.aetherlinux.ui.components.EmptyState
import org.aetherlinux.ui.theme.AetherIcons
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.termux.view.TerminalView
import org.aetherlinux.R
import org.aetherlinux.engine.terminal.GuestTerminalSession
import org.aetherlinux.engine.terminal.HardwareKeyboard
import org.aetherlinux.engine.terminal.TerminalAction
import org.aetherlinux.engine.terminal.TerminalFont
import org.aetherlinux.engine.terminal.TerminalSettingsStore
import org.aetherlinux.engine.terminal.TerminalState
import org.aetherlinux.runtime.process.ProcessSupervisor
import org.aetherlinux.session.SessionManager
import org.aetherlinux.session.SplitMode
import org.aetherlinux.session.TerminalWorkspace

/**
 * Terminal-Bereich: Tabs, optional zwei Bereiche nebeneinander/untereinander,
 * Sondertastenleiste (nur ohne Hardware-Tastatur, sofern nicht anders
 * eingestellt) und Einstellungen. Zustand (Sitzungen, Layout) liegt in
 * [SessionManager]/[TerminalWorkspace] und überlebt Navigation.
 */
@Composable
fun TerminalScreen(
    manager: SessionManager,
    workspace: TerminalWorkspace,
    settingsStore: TerminalSettingsStore,
    modifier: Modifier = Modifier,
    /** Öffnet ein Terminal der aktiven Instanz; null, wenn keine Instanz einsatzbereit ist. */
    onOpenTerminal: (() -> Unit)? = null,
) {
    val sessions by manager.sessions.collectAsStateWithLifecycle()
    val rawLayout by workspace.layout.collectAsStateWithLifecycle()
    val settings by settingsStore.settings.collectAsStateWithLifecycle()
    val processCount by manager.processCount.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val hostView = LocalView.current
    val hardwareKeyboard = HardwareKeyboard.isConnected(LocalConfiguration.current)

    val ids = sessions.map { it.id }
    val layout = rawLayout.reconcile(ids)
    LaunchedEffect(layout, rawLayout) { if (layout != rawLayout) workspace.update { it.reconcile(ids) } }

    // Hardware-Tastatur angeschlossen: Bildschirmtastatur ausblenden (ADR-028).
    LaunchedEffect(hardwareKeyboard) {
        if (hardwareKeyboard) {
            context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(hostView.windowToken, 0)
        }
    }

    if (sessions.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            EmptyState(
                icon = AetherIcons.Terminal,
                title = "Keine Terminal-Sitzung",
                text = if (onOpenTerminal != null) {
                    stringResource(R.string.terminal_empty)
                } else {
                    "Für ein Terminal wird eine einsatzbereite Linux-Instanz benötigt."
                },
                modifier = Modifier.widthIn(max = 520.dp),
                action = onOpenTerminal?.let { open ->
                    {
                        Button(onClick = open) {
                            Icon(AetherIcons.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Terminal öffnen")
                        }
                    }
                },
            )
        }
        return
    }

    var focusedView by remember { mutableStateOf<TerminalView?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    val latches = remember { ModifierLatches() }
    var latchTick by remember { mutableIntStateOf(0) }
    latches.onChanged = { latchTick++ }
    var message by remember { mutableStateOf<String?>(null) }

    val customFontStamp = settingsStore.customFontFile.lastModified()
    val typeface = remember(settings.font, customFontStamp) { resolveTypeface(context, settings.font, settingsStore) }
    val focused = manager.find(layout.focusedSession)

    fun tryOpenLike(template: GuestTerminalSession?): Int? = template?.let {
        runCatching { manager.openLike(it).id }.onFailure { e -> message = "Start fehlgeschlagen: ${e.message}" }.getOrNull()
    }

    val controller = object : TerminalController {
        override fun onAction(action: TerminalAction) {
            when (action) {
                TerminalAction.NEW_TAB -> tryOpenLike(focused)?.let { id -> workspace.update { it.select(id) } }
                TerminalAction.CLOSE_TAB -> focused?.let(manager::close)
                TerminalAction.NEXT_TAB -> workspace.update { it.reconcile(ids).cycle(ids, forward = true) }
                TerminalAction.PREVIOUS_TAB -> workspace.update { it.reconcile(ids).cycle(ids, forward = false) }
                TerminalAction.COPY -> focusedView?.let { v ->
                    if (v.isSelectingText) {
                        v.selectedText?.takeIf { it.isNotEmpty() }?.let { copyToClipboard(context, it) }
                        v.stopTextSelectionMode()
                    }
                }
                TerminalAction.PASTE -> manager.clipboardText()?.let { text -> focused?.paste(text) }
                TerminalAction.SPLIT_SIDE_BY_SIDE -> toggleSplit(workspace, ids, SplitMode.SIDE_BY_SIDE) { tryOpenLike(focused) }
                TerminalAction.SPLIT_STACKED -> toggleSplit(workspace, ids, SplitMode.STACKED) { tryOpenLike(focused) }
                TerminalAction.FOCUS_OTHER_PANE -> workspace.update { it.focusOther() }
                TerminalAction.FONT_LARGER -> settingsStore.update { it.withFontSize(it.fontSizeSp + 1) }
                TerminalAction.FONT_SMALLER -> settingsStore.update { it.withFontSize(it.fontSizeSp - 1) }
                TerminalAction.FONT_RESET -> settingsStore.update { it.withFontSize(org.aetherlinux.engine.terminal.TerminalSettings.DEFAULT_FONT_SIZE_SP) }
            }
        }

        override fun onZoom(larger: Boolean) = onAction(if (larger) TerminalAction.FONT_LARGER else TerminalAction.FONT_SMALLER)
        override fun onPaneFocused() = Unit
        override fun onCloseFinished() { focused?.let(manager::close) }
    }

    Column(modifier) {
        // Tabs
        Row(verticalAlignment = Alignment.CenterVertically) {
            val selectedIndex = sessions.indexOfFirst { it.id == layout.focusedSession }.coerceAtLeast(0)
            PrimaryScrollableTabRow(selectedTabIndex = selectedIndex, modifier = Modifier.weight(1f), edgePadding = 0.dp) {
                sessions.forEach { s ->
                    SessionTab(s, selected = s.id == layout.focusedSession, onSelect = { workspace.update { it.select(s.id) } }, onClose = { manager.close(s) })
                }
            }
            IconButton(onClick = { controller.onAction(TerminalAction.NEW_TAB) }) {
                Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.terminal_new_tab))
            }
            IconToggleButton(
                checked = layout.split == SplitMode.SIDE_BY_SIDE,
                onCheckedChange = { controller.onAction(TerminalAction.SPLIT_SIDE_BY_SIDE) },
            ) { Icon(AetherIcons.SplitColumns, contentDescription = "Nebeneinander teilen") }
            IconToggleButton(
                checked = layout.split == SplitMode.STACKED,
                onCheckedChange = { controller.onAction(TerminalAction.SPLIT_STACKED) },
            ) { Icon(AetherIcons.SplitRows, contentDescription = "Untereinander teilen") }
            TextButton(onClick = { controller.onAction(TerminalAction.FONT_SMALLER) }) { Text("A−") }
            Text("${settings.fontSizeSp}", style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { controller.onAction(TerminalAction.FONT_LARGER) }) { Text("A+") }
            IconButton(onClick = { showSettings = true }) {
                Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.terminal_settings))
            }
        }

        // Bereiche
        @Composable
        fun pane(id: Int?, index: Int, mod: Modifier) {
            val session = manager.find(id) ?: return
            val isFocused = if (layout.split == SplitMode.NONE) true else layout.focusedPane == index
            TerminalPane(
                session = session,
                focused = isFocused,
                showFocusFrame = layout.split != SplitMode.NONE,
                fontSizeSp = settings.fontSizeSp,
                typeface = typeface,
                controller = object : TerminalController by controller {
                    override fun onPaneFocused() {
                        if (layout.split != SplitMode.NONE && layout.focusedPane != index) {
                            workspace.update { it.copy(focusedPane = index) }
                        }
                    }
                    override fun onCloseFinished() = manager.close(session)
                },
                latches = latches,
                onViewChanged = { focusedView = it },
                modifier = mod,
            )
        }
        when (layout.split) {
            SplitMode.NONE -> pane(layout.primary, 0, Modifier.weight(1f).fillMaxWidth())
            SplitMode.SIDE_BY_SIDE -> Row(Modifier.weight(1f).fillMaxWidth()) {
                pane(layout.primary, 0, Modifier.weight(1f).fillMaxSize())
                pane(layout.secondary, 1, Modifier.weight(1f).fillMaxSize())
            }
            SplitMode.STACKED -> Column(Modifier.weight(1f).fillMaxWidth()) {
                pane(layout.primary, 0, Modifier.weight(1f).fillMaxWidth())
                pane(layout.secondary, 1, Modifier.weight(1f).fillMaxWidth())
            }
        }

        if (settings.showExtraKeys(hardwareKeyboard)) {
            ExtraKeysRow(latches, latchTick, { focusedView }, onPaste = { controller.onAction(TerminalAction.PASTE) })
        }
        val state = focused?.state?.collectAsStateWithLifecycle()?.value
        Text(
            stringResource(R.string.terminal_processes, processCount, ProcessSupervisor.ANDROID_PHANTOM_PROCESS_LIMIT) +
                (if (state is TerminalState.Exited) " · " + stringResource(R.string.terminal_exited, state.exitCode) else "") +
                (focused?.startError?.let { " · $it" } ?: "") +
                (message?.let { " · $it" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }

    if (showSettings) {
        TerminalSettingsDialog(settingsStore, onDismiss = { showSettings = false })
    }
}

@Composable
private fun SessionTab(session: GuestTerminalSession, selected: Boolean, onSelect: () -> Unit, onClose: () -> Unit) {
    val title by session.title.collectAsStateWithLifecycle()
    val state by session.state.collectAsStateWithLifecycle()
    Tab(
        selected = selected,
        onClick = onSelect,
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${session.id}: ${title.take(28)}" + if (state is TerminalState.Exited) " ✕" else "", maxLines = 1)
                IconButton(onClick = onClose, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.terminal_close), modifier = Modifier.size(16.dp))
                }
            }
        },
    )
}

/** Sondertasten für Bildschirmtastaturen: einrastende Modifikatoren und Tasten, die dort fehlen. */
@Composable
private fun ExtraKeysRow(latches: ModifierLatches, tick: Int, view: () -> TerminalView?, onPaste: () -> Unit) {
    fun key(code: Int) {
        val v = view() ?: return
        v.onKeyDown(code, KeyEvent(KeyEvent.ACTION_DOWN, code))
        v.onKeyUp(code, KeyEvent(KeyEvent.ACTION_UP, code))
    }
    fun text(s: String) {
        val v = view() ?: return
        s.codePoints().forEach { v.inputCodePoint(TerminalView.KEY_EVENT_SOURCE_VIRTUAL_KEYBOARD, it, false, false) }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = { key(KeyEvent.KEYCODE_ESCAPE) }) { Text("Esc") }
        OutlinedButton(onClick = { key(KeyEvent.KEYCODE_TAB) }) { Text("Tab") }
        tick.let {
            FilterChip(selected = latches.ctrl, onClick = { latches.ctrl = !latches.ctrl; latches.onChanged?.invoke() }, label = { Text("Strg") })
            FilterChip(selected = latches.alt, onClick = { latches.alt = !latches.alt; latches.onChanged?.invoke() }, label = { Text("Alt") })
            FilterChip(selected = latches.shift, onClick = { latches.shift = !latches.shift; latches.onChanged?.invoke() }, label = { Text("⇧") })
        }
        listOf(
            "←" to KeyEvent.KEYCODE_DPAD_LEFT, "↓" to KeyEvent.KEYCODE_DPAD_DOWN, "↑" to KeyEvent.KEYCODE_DPAD_UP,
            "→" to KeyEvent.KEYCODE_DPAD_RIGHT, "Pos1" to KeyEvent.KEYCODE_MOVE_HOME, "Ende" to KeyEvent.KEYCODE_MOVE_END,
            "Bild↑" to KeyEvent.KEYCODE_PAGE_UP, "Bild↓" to KeyEvent.KEYCODE_PAGE_DOWN,
        ).forEach { (label, code) -> OutlinedButton(onClick = { key(code) }) { Text(label) } }
        listOf("~", "|", "/", "-").forEach { s -> OutlinedButton(onClick = { text(s) }) { Text(s) } }
        (1..12).forEach { n -> OutlinedButton(onClick = { key(KeyEvent.KEYCODE_F1 + n - 1) }) { Text("F$n") } }
        OutlinedButton(onClick = onPaste) { Text(stringResource(R.string.terminal_paste)) }
    }
}

private fun toggleSplit(workspace: TerminalWorkspace, ids: List<Int>, mode: SplitMode, newSession: () -> Int?) {
    val current = workspace.layout.value.reconcile(ids)
    val target = if (current.split == mode) SplitMode.NONE else mode
    // Neue Sitzung nur öffnen, wenn keine zweite vorhanden ist (außerhalb von update, da Seiteneffekt).
    val extra = if (target != SplitMode.NONE && ids.none { it != current.primary }) newSession() else null
    val open = if (extra != null) ids + extra else ids
    workspace.update { it.reconcile(open).split(target, open) { null } }
}

private fun copyToClipboard(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Aether Linux Terminal", text))
}

/** Schrift laut Einstellung; fällt bei Fehlern auf System-Monospace zurück. */
internal fun resolveTypeface(context: Context, font: TerminalFont, store: TerminalSettingsStore): Typeface = when (font) {
    TerminalFont.NERD_FONT -> runCatching { context.resources.getFont(R.font.jetbrains_mono_nerd_font_mono) }.getOrNull()
    TerminalFont.SYSTEM_MONOSPACE -> Typeface.MONOSPACE
    TerminalFont.CUSTOM -> store.customFontFile.takeIf { it.isFile }?.let { runCatching { Typeface.Builder(it).build() }.getOrNull() }
} ?: Typeface.MONOSPACE
