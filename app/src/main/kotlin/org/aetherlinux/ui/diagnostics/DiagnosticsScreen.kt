package org.aetherlinux.ui.diagnostics

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.aetherlinux.diagnostics.CrashLog
import org.aetherlinux.ui.components.InlineMessage
import org.aetherlinux.ui.components.Tone
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DiagnosticsUiState(
    val running: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val crashReports: Int = 0,
    val hasErrors: Boolean = false,
)

class DiagnosticsViewModel(
    private val collect: suspend () -> String,
    private val crashes: CrashLog,
) : ViewModel() {
    private val _state = MutableStateFlow(DiagnosticsUiState())
    val state: StateFlow<DiagnosticsUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            val count = crashes.reports().size
            val errors = crashes.errors().isNotEmpty()
            _state.update { it.copy(crashReports = count, hasErrors = errors) }
        }
    }

    /** Erzeugt den Bericht und schreibt ihn in die vom Nutzer gewählte Datei. */
    fun export(target: Uri, open: (Uri) -> OutputStream?) {
        if (_state.value.running) return
        _state.update { it.copy(running = true, message = null, error = null) }
        viewModelScope.launch {
            try {
                val text = collect()
                withContext(Dispatchers.IO) {
                    val out = open(target) ?: error("Datei lässt sich nicht öffnen")
                    out.use { it.write(text.toByteArray()) }
                }
                _state.update { it.copy(running = false, message = "Bericht gespeichert (${text.length / 1024} KB).") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(running = false, error = "Export fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    fun clear() {
        viewModelScope.launch(Dispatchers.IO) {
            crashes.clear()
            _state.update { it.copy(crashReports = 0, hasErrors = false, message = "Absturzberichte und Fehlerprotokoll gelöscht.") }
        }
    }
}

/** Einstellungen → Diagnose: Bericht über den Android-Dateiauswahldialog speichern (ohne ADB). */
@Composable
fun DiagnosticsContent(viewModel: DiagnosticsViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.refresh() }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) viewModel.export(uri) { context.contentResolver.openOutputStream(it, "wt") }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Der Diagnosebericht hilft bei Fehlermeldungen. Er enthält App-Version, Gerät und Android-Version, " +
                "die Kompatibilitätsprüfung, Installationsstand und -protokolle der Instanzen, Desktop-Protokolle, " +
                "Absturzberichte und das Android-Log dieser App. Läuft der Desktop, kommt die Desktop-Diagnose dazu: " +
                "Umgebung, Prozesse, Sockets, Bibliotheken und ein Starttest von xterm, Konsole, Dolphin, Kate und " +
                "qtdiag6 – deren Fenster öffnen sich dabei kurz im Desktop und werden wieder geschlossen.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "Nicht enthalten sind Instanz-Konfiguration (Umgebungsvariablen, Autostart-Skript), Dateien aus Linux " +
                "und Konten. Werte hinter „password=“, „token:“ usw. werden geschwärzt. Der Bericht wird nur gespeichert, " +
                "nicht gesendet – bitte vor dem Teilen durchsehen. Das Erstellen dauert einige Sekunden, mit laufendem " +
                "Desktop bis zu einige Minuten.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "Gespeicherte Absturzberichte: ${state.crashReports}" + if (state.hasErrors) " · Fehlerprotokoll vorhanden" else "",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { save.launch("aether-diagnose-${fileStamp()}.txt") }, enabled = !state.running) {
                Text("Diagnosebericht exportieren …")
            }
            OutlinedButton(onClick = { confirmClear = true }, enabled = !state.running && (state.crashReports > 0 || state.hasErrors)) {
                Text("Absturzberichte löschen")
            }
            if (state.running) CircularProgressIndicator()
        }
        state.message?.let { InlineMessage(it, tone = Tone.IDLE) }
        state.error?.let { InlineMessage(it) }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Absturzberichte löschen?") },
            text = { Text("Gespeicherte Absturzberichte und das Fehlerprotokoll werden gelöscht. Exportierte Berichte bleiben erhalten.") },
            confirmButton = { TextButton(onClick = { confirmClear = false; viewModel.clear() }) { Text("Löschen") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Abbrechen") } },
        )
    }
}

private fun fileStamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
