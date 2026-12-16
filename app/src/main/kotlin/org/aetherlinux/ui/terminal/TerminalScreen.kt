package org.aetherlinux.ui.terminal

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.aetherlinux.R
import org.aetherlinux.engine.terminal.TerminalKey
import org.aetherlinux.engine.terminal.TerminalState
import org.aetherlinux.runtime.process.ProcessSupervisor
import org.aetherlinux.session.SessionManager

@Composable
fun TerminalScreen(manager: SessionManager, selectedId: Int?, onSelect: (Int?) -> Unit, modifier: Modifier = Modifier) {
    val sessions by manager.sessions.collectAsStateWithLifecycle()
    val processCount by manager.processCount.collectAsStateWithLifecycle()
    if (sessions.isEmpty()) {
        Box(modifier.padding(24.dp)) { Text(stringResource(R.string.terminal_empty)) }
        return
    }
    val current = sessions.firstOrNull { it.id == selectedId } ?: sessions.last()
    val state by current.state.collectAsStateWithLifecycle()
    val version by current.version.collectAsStateWithLifecycle()
    var ctrl by remember { mutableStateOf(false) }
    var alt by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<TerminalView?>(null) }
    var fontSize by remember { mutableIntStateOf(13) }
    val context = LocalContext.current

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PrimaryScrollableTabRow(selectedTabIndex = sessions.indexOf(current).coerceAtLeast(0), modifier = Modifier.weight(1f)) {
                sessions.forEach { s ->
                    val st by s.state.collectAsStateWithLifecycle()
                    Tab(
                        selected = s == current,
                        onClick = { onSelect(s.id) },
                        text = { Text("${s.id}: ${s.title}" + if (st is TerminalState.Exited) " ✕" else "") },
                    )
                }
            }
            IconButton(onClick = { manager.close(current); onSelect(null) }) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.terminal_close))
            }
        }
        AndroidView(
            factory = { ctx -> TerminalView(ctx).also { v -> view = v; v.onModifiersConsumed = { ctrl = false; alt = false } } },
            update = { v ->
                if (v.session !== current) v.session = current
                v.ctrlLatched = ctrl
                v.altLatched = alt
                v.invalidate()
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        LaunchedEffect(version, current) { view?.invalidate() }
        LaunchedEffect(current) { view?.requestFocus() }
        LaunchedEffect(fontSize) { view?.setTextSizeSp(fontSize.toFloat()) }
        // Zusatztasten für Bildschirmtastaturen; mit Hardware-Tastatur optional.
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(selected = ctrl, onClick = { ctrl = !ctrl }, label = { Text("Strg") })
            FilterChip(selected = alt, onClick = { alt = !alt }, label = { Text("Alt") })
            listOf("Esc" to TerminalKey.ESCAPE, "Tab" to TerminalKey.TAB, "↑" to TerminalKey.UP, "↓" to TerminalKey.DOWN,
                "←" to TerminalKey.LEFT, "→" to TerminalKey.RIGHT, "Pos1" to TerminalKey.HOME, "Ende" to TerminalKey.END,
                "Bild↑" to TerminalKey.PAGE_UP, "Bild↓" to TerminalKey.PAGE_DOWN).forEach { (label, key) ->
                OutlinedButton(onClick = { view?.sendKey(key) }) { Text(label) }
            }
            OutlinedButton(onClick = {
                val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
                clip?.getItemAt(0)?.coerceToText(context)?.let { view?.paste(it.toString()) }
            }) { Text("Einfügen") }
            OutlinedButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText("Terminal", current.screenText()))
            }) { Text("Kopieren") }
            OutlinedButton(onClick = { fontSize = (fontSize - 1).coerceAtLeast(8) }) { Text("A−") }
            OutlinedButton(onClick = { fontSize = (fontSize + 1).coerceAtMost(28) }) { Text("A+") }
            Text(
                stringResource(R.string.terminal_processes, processCount, ProcessSupervisor.ANDROID_PHANTOM_PROCESS_LIMIT) +
                    if (state is TerminalState.Exited) " · beendet" else "",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

