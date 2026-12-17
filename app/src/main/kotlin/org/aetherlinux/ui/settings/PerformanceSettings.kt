package org.aetherlinux.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.aetherlinux.desktop.DesktopSettingsStore
import org.aetherlinux.engine.terminal.TerminalSettingsStore
import org.aetherlinux.performance.PerformanceProfile

/** Auswahl des Leistungsprofils (ADR-041); setzt Desktop- und Terminal-Werte. */
@Composable
fun PerformanceSettingsContent(desktop: DesktopSettingsStore, terminal: TerminalSettingsStore, modifier: Modifier = Modifier) {
    val d by desktop.settings.collectAsStateWithLifecycle()
    val t by terminal.settings.collectAsStateWithLifecycle()
    val current = PerformanceProfile.matching(d, t)
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PerformanceProfile.entries.forEach { p ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = current == p, role = Role.RadioButton) {
                    desktop.update(p::applyTo)
                    terminal.update(p::applyTo)
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = current == p, onClick = null)
                Column(Modifier.weight(1f)) {
                    Text(p.title + if (p == PerformanceProfile.DEFAULT) " (Standard)" else "", style = MaterialTheme.typography.titleSmall)
                    Text(p.summary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (current == null) Text("Individuell angepasst – einzelne Werte weichen von allen Profilen ab.", style = MaterialTheme.typography.bodySmall)
        Text(
            "Desktop-Werte gelten ab dem nächsten Start der Desktop-Sitzung, der Scrollback für neue Terminals. " +
                "Wie stark ein Profil CPU-Last und Akkuverbrauch senkt, hängt vom Gerät ab und wurde nicht auf Zielhardware gemessen.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
