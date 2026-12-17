package org.aetherlinux.ui.instance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import org.aetherlinux.instance.InstanceConfig

@Composable
fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String, (List<String>) -> Unit) -> Unit) {
    var name by remember { mutableStateOf(current) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Instanz umbenennen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, isError = errors.isNotEmpty())
                Text("Die Id (Verzeichnisname) bleibt unverändert.", style = MaterialTheme.typography.bodySmall)
                errors.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name) { errors = it } }) { Text("Speichern") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** Bearbeitet die Instanzkonfiguration; Prüfung durch [InstanceConfig.validate]. */
@Composable
fun ConfigDialog(current: InstanceConfig, onDismiss: () -> Unit, onSave: (InstanceConfig, (List<String>) -> Unit) -> Unit) {
    var hostname by remember { mutableStateOf(current.hostname) }
    var locale by remember { mutableStateOf(current.locale) }
    var timezone by remember { mutableStateOf(current.timezone) }
    var dns by remember { mutableStateOf(current.dnsServers.joinToString(", ")) }
    var env by remember { mutableStateOf(current.environment.entries.joinToString("\n") { "${it.key}=${it.value}" }) }
    var autostart by remember { mutableStateOf(current.autostart) }
    var autostartUser by remember { mutableStateOf(current.autostartUser.orEmpty()) }
    var lanServers by remember { mutableStateOf(current.lanServers) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Konfiguration") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(hostname, { hostname = it.trim().lowercase() }, label = { Text("Hostname") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(locale, { locale = it.trim() }, label = { Text("Locale (LANG), z. B. de_DE.UTF-8") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(timezone, { timezone = it.trim() }, label = { Text("Zeitzone (TZ), z. B. Europe/Berlin") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    dns, { dns = it }, label = { Text("DNS-Server (leer = Android-Netzwerk)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    env, { env = it }, label = { Text("Umgebungsvariablen (NAME=wert, je Zeile)") },
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace), minLines = 2, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    autostart, { autostart = it }, label = { Text("Autostart-Skript (bash)") },
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace), minLines = 3, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    autostartUser, { autostartUser = it.trim() }, label = { Text("Autostart-Benutzer (leer = Standardbenutzer)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth().toggleable(value = lanServers, role = Role.Checkbox, onValueChange = { lanServers = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = lanServers, onCheckedChange = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Server im lokalen Netz erreichbar machen")
                }
                Text(
                    if (lanServers) {
                        "Achtung: Server im Gast (z. B. Webserver, SSH) sind dann für alle Geräte im selben Netz erreichbar. " +
                            "Nur in vertrauenswürdigen Netzen und mit eigener Authentifizierung verwenden."
                    } else {
                        "Standard: Server im Gast sind nur auf diesem Gerät (127.0.0.1) erreichbar."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (lanServers) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Wirksam ab dem nächsten Start eines Terminals, Desktops oder der Instanz. Der Kernel-Hostname (uname -n) " +
                        "bleibt der von Android; geändert werden /etc/hostname, /etc/hosts und \$HOSTNAME.",
                    style = MaterialTheme.typography.bodySmall,
                )
                errors.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsed = parseEnvironment(env)
                if (parsed.second.isNotEmpty()) {
                    errors = parsed.second
                    return@TextButton
                }
                val config = InstanceConfig(
                    hostname = hostname,
                    locale = locale,
                    timezone = timezone,
                    dnsServers = dns.split(',', ' ', '\n').map(String::trim).filter(String::isNotEmpty),
                    environment = parsed.first,
                    autostart = autostart.replace("\r", ""),
                    autostartUser = autostartUser.ifEmpty { null },
                    lanServers = lanServers,
                )
                onSave(config) { errors = it }
            }) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

/** `NAME=wert` je Zeile; leere Zeilen und `#`-Kommentare werden ignoriert. */
internal fun parseEnvironment(text: String): Pair<Map<String, String>, List<String>> {
    val map = LinkedHashMap<String, String>()
    val errors = ArrayList<String>()
    text.lines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
        val i = line.indexOf('=')
        if (i <= 0) errors += "Zeile ohne '=': $line" else map[line.substring(0, i).trim()] = line.substring(i + 1)
    }
    return map to errors
}
