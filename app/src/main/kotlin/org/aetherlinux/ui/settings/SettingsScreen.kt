package org.aetherlinux.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.aetherlinux.R
import org.aetherlinux.engine.terminal.TerminalShortcuts
import org.aetherlinux.ui.components.KeyValue
import org.aetherlinux.ui.components.PageHeader
import org.aetherlinux.ui.components.Panel
import org.aetherlinux.ui.components.SectionLabel
import org.aetherlinux.ui.components.focusRing
import org.aetherlinux.ui.navigation.Destination
import org.aetherlinux.ui.navigation.NavigationShortcuts
import org.aetherlinux.ui.theme.AetherIcons
import org.aetherlinux.ui.theme.AetherPreview
import org.aetherlinux.ui.theme.AetherText
import org.aetherlinux.ui.theme.Spacing

/** Unterseiten des Bereichs „Einstellungen“. */
enum class SettingsSection(val title: String, val summary: String, val icon: ImageVector) {
    TERMINAL("Terminal", "Schrift, Scrollback, Sondertasten", AetherIcons.Terminal),
    DESKTOP("Desktop", "Skalierung, Auflösung, Bildrate, Eingabe, Audio", AetherIcons.Desktop),
    PERFORMANCE("Leistung", "Akku sparen, Ausgewogen, Leistung", AetherIcons.Memory),
    INPUT("Tastatur und Bedienung", "Tastenkürzel, Maus, Trackpad", AetherIcons.Keyboard),
    COMPATIBILITY("Kompatibilität", "Gerät und Android-Version prüfen", AetherIcons.Shield),
    RUNTIME("Runtime-Diagnose", "PRoot-Prüfungen ausführen", AetherIcons.Runtime),
    DIAGNOSTICS("Diagnosebericht", "Fehlerprotokolle und Gerätedaten exportieren", AetherIcons.Download),
    ABOUT("Über Aether Linux", "Version, Lizenz, Berechtigungen", AetherIcons.Info),
}

/**
 * Einstellungen als Liste/Detail. Auf breiten Fenstern stehen Liste und
 * Inhalt nebeneinander, sonst öffnet ein Eintrag die Unterseite (Zurück
 * führt zur Liste). Die Inhalte kommen von außen, damit jeder Abschnitt seine
 * echten Stores und ViewModels nutzt.
 */
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    content: @Composable (SettingsSection, Modifier) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val twoPane = maxWidth >= 760.dp
        if (twoPane) {
            val current = selected ?: SettingsSection.TERMINAL
            Row(Modifier.fillMaxSize()) {
                SettingsList(
                    selected = current,
                    onSelect = { selected = it },
                    modifier = Modifier.width(320.dp).fillMaxHeight(),
                )
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest),
                ) {
                    SectionHeader(current, onBack = null)
                    content(current, Modifier.weight(1f).fillMaxWidth())
                }
            }
        } else {
            val current = selected
            if (current == null) {
                SettingsList(selected = null, onSelect = { selected = it }, modifier = Modifier.fillMaxSize())
            } else {
                BackHandler { selected = null }
                Column(Modifier.fillMaxSize()) {
                    SectionHeader(current, onBack = { selected = null })
                    content(current, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(section: SettingsSection, onBack: (() -> Unit)?) {
    PageHeader(
        title = section.title,
        subtitle = section.summary,
        modifier = Modifier.padding(start = Spacing.xl, end = Spacing.xl, top = Spacing.xl, bottom = Spacing.s),
        navigation = onBack?.let { back ->
            {
                IconButton(onClick = back) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
                }
            }
        },
    )
}

@Composable
internal fun SettingsList(selected: SettingsSection?, onSelect: (SettingsSection) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        PageHeader(title = stringResource(R.string.nav_settings))
        SettingsSection.entries.forEach { section ->
            val isSelected = section == selected
            val shape = MaterialTheme.shapes.medium
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .background(if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background, shape)
                    .focusRing(shape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(section) })
                    .padding(horizontal = Spacing.l, vertical = Spacing.m),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.l),
            ) {
                Icon(section.icon, contentDescription = null, tint = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(section.title, style = MaterialTheme.typography.titleSmall)
                    Text(section.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(AetherIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Scrollbarer Rahmen für Einstellungsinhalte mit begrenzter Lesebreite. */
@Composable
fun SettingsPage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.xl, vertical = Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.l)) { content() }
    }
}

/** Übersicht aller Tastenkürzel und Eingabemöglichkeiten. */
@Composable
fun InputHelpContent(modifier: Modifier = Modifier) {
    SettingsPage(modifier) {
        Panel(Modifier.fillMaxWidth()) {
            SectionLabel("Navigation")
            Destination.entries.forEach { d -> ShortcutRow(NavigationShortcuts.label(d), stringResource(d.label)) }
            ShortcutRow("Tab / Umschalt+Tab", "Fokus zum nächsten / vorherigen Element")
            ShortcutRow("Eingabe / Leertaste", "Fokussiertes Element auslösen")
            Text(
                "Die Bereichskürzel verwenden die linke Alt-Taste, damit AltGr auf deutschen Tastaturen weiter Zeichen wie @ und € erzeugt. " +
                    "Sie funktionieren auch im Terminal und im Desktop.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Panel(Modifier.fillMaxWidth()) {
            SectionLabel("Dateien")
            ShortcutRow("Rücktaste / Alt+←", "Zurück")
            ShortcutRow("Alt+↑", "Übergeordneter Ordner")
            ShortcutRow("F5", "Aktualisieren")
            ShortcutRow("F2", "Umbenennen")
            ShortcutRow("Entf", "Löschen (mit Bestätigung)")
            ShortcutRow("Menütaste / Rechtsklick", "Kontextmenü")
        }
        Panel(Modifier.fillMaxWidth()) {
            SectionLabel("Terminal")
            TerminalShortcuts.HELP.forEach { (keys, action) -> ShortcutRow(keys, action) }
            Text(
                "Alle übrigen Tasten gehen unverändert an das Linux-Programm. Rechtsklick öffnet das Kontextmenü, Mittelklick fügt ein.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Panel(Modifier.fillMaxWidth()) {
            SectionLabel("Maus und Trackpad")
            Text(
                "Im Desktop werden Maus, Mausrad und Trackpad direkt an X11 weitergereicht. Für Touch-Bedienung gibt es den " +
                    "Trackpad-Modus (relativer Zeiger, Tippen = Klick, zwei Finger = Rechtsklick/Scrollen). In Listen zeigt der Zeiger " +
                    "anklickbare Elemente an; Rechtsklick öffnet Kontextmenüs.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun ShortcutRow(keys: String, action: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.xxs), horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
        Text(keys, style = AetherText.Mono, modifier = Modifier.weight(0.42f))
        Text(action, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.58f))
    }
}

/** Version, Lizenz und die tatsächlich angeforderten Berechtigungen (aus dem PackageManager). */
@Composable
fun AboutContent(versionName: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val permissions = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toList().orEmpty()
    }.getOrDefault(emptyList())
    SettingsPage(modifier) {
        Panel(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.about_title), style = MaterialTheme.typography.titleLarge)
            KeyValue("Version", versionName, mono = true)
            KeyValue("Lizenz", "GPL-3.0-or-later")
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(stringResource(R.string.about_body), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.about_phase), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Panel(Modifier.fillMaxWidth()) {
            SectionLabel("Drittanbieter-Komponenten")
            THIRD_PARTY_COMPONENTS.forEach { (name, license) -> KeyValue(name, license) }
            Text(
                "Lizenztexte liegen der App bei (assets/licenses). Quelltext und vollständige Liste: THIRD_PARTY_LICENSES.md im " +
                    "Quellrepository. Als Ganzes wird die App unter GPL-3.0 verbreitet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Panel(Modifier.fillMaxWidth()) {
            SectionLabel("Berechtigungen")
            if (permissions.isEmpty()) {
                Text("Keine", style = MaterialTheme.typography.bodyMedium)
            }
            permissions.forEach { p ->
                Column {
                    Text(p.substringAfterLast('.'), style = AetherText.Mono)
                    Text(permissionPurpose(p), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** In der APK enthaltene Fremdkomponenten (Details: THIRD_PARTY_LICENSES.md). */
internal val THIRD_PARTY_COMPONENTS = listOf(
    "PRoot (Termux-Fork)" to "GPL-2.0-or-later",
    "talloc" to "LGPL-3.0-or-later",
    "Termux terminal-emulator/-view" to "GPL-3.0-only, Teile Apache-2.0",
    "JetBrains Mono Nerd Font" to "OFL-1.1",
    "AndroidX, Jetpack Compose" to "Apache-2.0",
    "Kotlin, kotlinx.coroutines/serialization" to "Apache-2.0",
    "Apache Commons Compress/IO/Codec/Lang" to "Apache-2.0",
    "Bouncy Castle (bcprov, bcpg, bcutil)" to "MIT (Bouncy Castle Licence)",
)

internal fun permissionPurpose(permission: String): String = when (permission.substringAfterLast('.')) {
    "INTERNET" -> "Herunterladen des Root-Dateisystems und von Paketen (pacman)."
    "ACCESS_NETWORK_STATE" -> "Netzwerkstatus vor Downloads prüfen."
    "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE" -> "Laufende Linux-Prozesse im Hintergrund am Leben halten."
    "POST_NOTIFICATIONS" -> "Benachrichtigung des Hintergrunddienstes anzeigen."
    else -> "Von Android oder einer Bibliothek angefordert."
}

@Preview(name = "Einstellungen – Liste", widthDp = 400, heightDp = 720)
@Composable
internal fun SettingsListPreview() = AetherPreview { SettingsList(selected = null, onSelect = {}) }

@Preview(name = "Einstellungen – Tastatur", widthDp = 800, heightDp = 900)
@Composable
internal fun InputHelpPreview() = AetherPreview { InputHelpContent() }
