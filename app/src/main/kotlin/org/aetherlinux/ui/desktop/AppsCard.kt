package org.aetherlinux.ui.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.aetherlinux.desktop.AppManager
import org.aetherlinux.desktop.DesktopManager
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.linux.AppCatalog
import org.aetherlinux.runtime.linux.CatalogApp
import org.aetherlinux.runtime.linux.DesktopEntries
import org.aetherlinux.ui.components.AetherCard

/**
 * Anwendungen (ADR-047): Katalog mit Installation/Deinstallation (pacman, nur auf Knopfdruck),
 * Fortschritt und Protokoll sowie alle grafischen Anwendungen laut `.desktop`-Dateien zum Starten.
 * Starten ohne laufenden Desktop merkt den Start vor und startet die Sitzung ([onStartDesktop]).
 */
@Composable
internal fun AppsCard(
    apps: AppManager,
    desktop: DesktopManager,
    instanceId: String,
    user: GuestUser,
    /** Desktop-Pakete installiert: nur dann kann die Sitzung für einen App-Start hochfahren. */
    desktopReady: Boolean,
    onStartDesktop: () -> Unit,
) {
    val jobs by apps.jobs.collectAsStateWithLifecycle()
    val job = jobs[instanceId]
    var status by remember(instanceId) { mutableStateOf<AppCatalog.Status?>(null) }
    var entries by remember(instanceId) { mutableStateOf<List<DesktopEntries.Entry>>(emptyList()) }
    var error by remember(instanceId) { mutableStateOf<String?>(null) }
    var message by remember(instanceId) { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf<CatalogApp?>(null) }

    // Neu laden beim Öffnen und nach jedem beendeten Auftrag.
    LaunchedEffect(instanceId, job?.running) {
        if (job?.running == true) return@LaunchedEffect
        error = null
        try {
            entries = apps.entries(instanceId, user)
            status = apps.status(instanceId)
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    fun launch(desktopId: String, title: String) {
        message = when (desktop.launchApp(instanceId, desktopId)) {
            DesktopManager.LaunchResult.STARTED -> "$title wird gestartet."
            DesktopManager.LaunchResult.NEEDS_DESKTOP ->
                if (desktopReady) { onStartDesktop(); "$title startet, sobald der Desktop läuft." }
                else "Für $title zuerst den Desktop installieren."
            DesktopManager.LaunchResult.REFUSED -> "$title kann gerade nicht gestartet werden (Instanz gesperrt oder ungültige Anwendung)."
        }
    }

    val busy = job?.running == true
    val installedIds = entries.map { it.id }.toSet()
    AetherCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Anwendungen", style = MaterialTheme.typography.titleMedium)
            Text(
                "Pakete aus den offiziellen Arch-Linux-ARM-Quellen; installiert wird nur auf Knopfdruck (pacman -Syu als root im Gast). " +
                    "Anwendungen laufen in der Desktop-Sitzung der Instanz.",
                style = MaterialTheme.typography.bodySmall,
            )
            error?.let { Text("Paketstatus nicht lesbar: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

            job?.let { j ->
                val app = AppCatalog.APPS.firstOrNull { it.id == j.appId }
                HorizontalDivider()
                Text("${j.action.title} ${app?.title ?: j.appId}: ${j.phase}", style = MaterialTheme.typography.labelLarge)
                if (j.running) {
                    val f = j.fraction
                    if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                j.error?.let { Text("Fehler: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (j.log.isNotEmpty() && (j.running || j.error != null)) LogText(j.log.takeLast(if (j.error != null) 20 else 6))
                if (!j.running) Text("Protokoll: ${apps.logFile(instanceId, j.appId).path}", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
            }

            val s = status
            AppCatalog.APPS.forEach { app ->
                val installed = s != null && app.packages.all { it in s.installed }
                val available = s != null && app.packages.all { it in s.available }
                val launchId = app.desktopIds.firstOrNull { it in installedIds }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(app.title, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            when {
                                s == null -> "Status wird geprüft …"
                                installed -> "Installiert"
                                available -> "Verfügbar (${app.packages.joinToString(", ")})"
                                else -> "Kein aarch64-Paket in den Paketquellen gefunden"
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (app.note != null && !installed) Text(app.note!!, style = MaterialTheme.typography.bodySmall)
                    }
                    when {
                        installed -> {
                            if (launchId != null) OutlinedButton(onClick = { launch(launchId, app.title) }) { Text("Starten") }
                            if (!app.core) TextButton(onClick = { confirmRemove = app }, enabled = !busy) { Text("Entfernen") }
                        }
                        available -> OutlinedButton(onClick = {
                            message = if (apps.install(instanceId, app)) null else "Es läuft bereits ein Paketauftrag oder eine Sicherung."
                        }, enabled = !busy) { Text("Installieren") }
                    }
                }
            }
            AppCatalog.UNAVAILABLE.forEach { (title, reason) ->
                Text("$title: $reason", style = MaterialTheme.typography.bodySmall)
            }

            val catalogIds = AppCatalog.APPS.flatMap { it.desktopIds }.toSet()
            val others = entries.filter { it.id !in catalogIds && !it.terminal }
            if (others.isNotEmpty()) {
                HorizontalDivider()
                Text("Weitere installierte Anwendungen", style = MaterialTheme.typography.labelLarge)
                others.forEach { e ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(e.name, style = MaterialTheme.typography.bodyMedium)
                            e.comment?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                        TextButton(onClick = { launch(e.id, e.name) }) { Text("Starten") }
                    }
                }
            }
        }
    }

    confirmRemove?.let { app ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("${app.title} entfernen?") },
            text = {
                Text(
                    "Entfernt ${app.packages.joinToString(", ")} und nicht mehr benötigte Abhängigkeiten (pacman -Rns). " +
                        "Einstellungen und Dateien im Home-Verzeichnis bleiben erhalten.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = null
                    if (!apps.remove(instanceId, app)) message = "Es läuft bereits ein Paketauftrag oder eine Sicherung."
                }) { Text("Entfernen") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Abbrechen") } },
        )
    }
}

/** Menüinhalt „Anwendungen“ der Viewer-Leiste: installierte grafische Anwendungen starten. */
@Composable
internal fun AppsMenuContent(apps: AppManager, desktop: DesktopManager, active: DesktopManager.Active, close: () -> Unit) {
    var entries by remember { mutableStateOf<List<DesktopEntries.Entry>?>(null) }
    LaunchedEffect(active.instanceId) {
        entries = runCatching { apps.entries(active.instanceId, active.user) }.getOrDefault(emptyList())
    }
    val list = entries
    when {
        list == null -> Text("Lese Anwendungen …", Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        list.isEmpty() -> Text("Keine grafischen Anwendungen gefunden.", Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        else -> list.filter { !it.terminal }.forEach { e ->
            DropdownMenuItem(text = { Text(e.name) }, onClick = { close(); desktop.launchApp(active.instanceId, e.id) })
        }
    }
    val last = desktop.lastLaunch ?: return
    val log = remember(last) { desktop.launchLog(last) } ?: return
    HorizontalDivider()
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text("Startprotokoll $last", style = MaterialTheme.typography.labelMedium)
        LogText(log.takeLast(12).ifEmpty { listOf("(keine Ausgabe)") })
    }
}

@Composable
private fun LogText(lines: List<String>) {
    Text(lines.joinToString("\n"), fontFamily = FontFamily.Monospace, fontSize = 11.sp, style = MaterialTheme.typography.bodySmall)
}
