package org.aetherlinux.ui.terminal

import android.graphics.Typeface
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.File
import org.aetherlinux.R
import org.aetherlinux.engine.terminal.ExtraKeysMode
import org.aetherlinux.engine.terminal.TerminalFont
import org.aetherlinux.engine.terminal.TerminalSettings
import org.aetherlinux.engine.terminal.TerminalSettingsStore
import org.aetherlinux.engine.terminal.TerminalShortcuts

/** Terminal-Einstellungen als Dialog (aus der Terminal-Werkzeugleiste). */
@Composable
fun TerminalSettingsDialog(store: TerminalSettingsStore, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        title = { Text(stringResource(R.string.terminal_settings)) },
        text = { TerminalSettingsContent(store, Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) },
    )
}

/**
 * Terminal-Einstellungen: Schrift, Scrollback, Sondertastenleiste, Tastenkürzel.
 * Wird im Dialog und im Bereich „Einstellungen“ verwendet; Änderungen gehen
 * direkt in den [TerminalSettingsStore] und gelten für offene Sitzungen sofort.
 */
@Composable
fun TerminalSettingsContent(store: TerminalSettingsStore, modifier: Modifier = Modifier) {
    val settings by store.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var importMessage by remember { mutableStateOf<String?>(null) }
    val importFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importMessage = runCatching {
            importFontFile(context.contentResolver.openInputStream(uri) ?: error("Datei nicht lesbar"), store.customFontFile)
            store.update { it.copy(font = TerminalFont.CUSTOM) }
            "Schrift importiert"
        }.getOrElse { "Import fehlgeschlagen: ${it.message}" }
    }

    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Section("Schrift")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("Nerd Font (JetBrains Mono)", settings.font == TerminalFont.NERD_FONT) { store.update { it.copy(font = TerminalFont.NERD_FONT) } }
            Choice("System-Monospace", settings.font == TerminalFont.SYSTEM_MONOSPACE) { store.update { it.copy(font = TerminalFont.SYSTEM_MONOSPACE) } }
            if (store.customFontFile.isFile) {
                Choice("Eigene Schrift", settings.font == TerminalFont.CUSTOM) { store.update { it.copy(font = TerminalFont.CUSTOM) } }
            }
        }
        OutlinedButton(onClick = {
            importFont.launch(arrayOf("font/ttf", "font/otf", "font/sfnt", "application/x-font-ttf", "application/font-sfnt", "application/octet-stream"))
        }) { Text("TTF/OTF importieren …") }
        importMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Text(
            "Für Symbole in Prompts (Powerline, Nerd-Icons) eine „Mono“-Variante einer Nerd Font verwenden.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Größe: ${settings.fontSizeSp} sp")
            OutlinedButton(onClick = { store.update { it.withFontSize(it.fontSizeSp - 1) } }) { Text("−") }
            OutlinedButton(onClick = { store.update { it.withFontSize(it.fontSizeSp + 1) } }) { Text("+") }
        }

        Section("Scrollback (Zeilen, gilt für neue Sitzungen)")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TerminalSettings.SCROLLBACK_CHOICES.forEach { n ->
                Choice("$n", settings.scrollbackLines == n) { store.update { it.copy(scrollbackLines = n) } }
            }
        }

        Section("Sondertastenleiste")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("Automatisch (nur ohne Hardware-Tastatur)", settings.extraKeys == ExtraKeysMode.AUTO) { store.update { it.copy(extraKeys = ExtraKeysMode.AUTO) } }
            Choice("Immer", settings.extraKeys == ExtraKeysMode.ALWAYS) { store.update { it.copy(extraKeys = ExtraKeysMode.ALWAYS) } }
            Choice("Nie", settings.extraKeys == ExtraKeysMode.NEVER) { store.update { it.copy(extraKeys = ExtraKeysMode.NEVER) } }
        }

        Section("Tastenkürzel")
        TerminalShortcuts.HELP.forEach { (keys, action) ->
            Text("$keys – $action", style = MaterialTheme.typography.bodySmall)
        }
        Text(
            "Alle anderen Tasten (Strg+C, Strg+D, Alt+…, F1–F12, Pfeile, Pos1/Ende, Bild↑/↓) gehen unverändert an das Programm. " +
                "Rechtsklick öffnet das Kontextmenü, Mittelklick fügt ein, Langdruck markiert Text.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

/** Kopiert und prüft eine Schriftdatei (max. 32 MiB); ersetzt die bisherige nur bei Erfolg. */
private fun importFontFile(input: java.io.InputStream, target: File) {
    target.parentFile?.mkdirs()
    val tmp = File(target.parentFile, target.name + ".tmp")
    input.use { src ->
        tmp.outputStream().use { dst ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = src.read(buffer)
                if (n < 0) break
                total += n
                require(total <= MAX_FONT_BYTES) { "Datei zu groß" }
                dst.write(buffer, 0, n)
            }
        }
    }
    val typeface = runCatching { Typeface.Builder(tmp).build() }.getOrNull()
    if (typeface == null) {
        tmp.delete()
        error("keine gültige TTF/OTF-Schrift")
    }
    if (!tmp.renameTo(target)) {
        tmp.delete()
        error("Speichern fehlgeschlagen")
    }
}

private const val MAX_FONT_BYTES = 32L * 1024 * 1024
