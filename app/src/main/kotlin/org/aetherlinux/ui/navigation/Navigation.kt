package org.aetherlinux.ui.navigation

import android.view.KeyEvent
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.aetherlinux.R
import org.aetherlinux.ui.components.StatusDot
import org.aetherlinux.ui.components.Tone
import org.aetherlinux.ui.components.focusRing
import org.aetherlinux.ui.theme.AetherIcons
import org.aetherlinux.ui.theme.AetherPalette
import org.aetherlinux.ui.theme.AetherPreview
import org.aetherlinux.ui.theme.AetherText
import org.aetherlinux.ui.theme.Spacing

/** Die sechs Bereiche der App, in Navigationsreihenfolge (= Tastenkürzel 1–6). */
enum class Destination(@StringRes val label: Int, @StringRes val shortLabel: Int, val icon: ImageVector) {
    DASHBOARD(R.string.nav_dashboard, R.string.nav_dashboard_short, AetherIcons.Dashboard),
    TERMINAL(R.string.nav_terminal, R.string.nav_terminal, AetherIcons.Terminal),
    DESKTOP(R.string.nav_desktop, R.string.nav_desktop, AetherIcons.Desktop),
    INSTANCES(R.string.nav_instances, R.string.nav_instances_short, AetherIcons.Instances),
    FILES(R.string.nav_files, R.string.nav_files, AetherIcons.Files),
    SETTINGS(R.string.nav_settings, R.string.nav_settings_short, Icons.Outlined.Settings),
}

/** Navigationsform je nach Fenstergröße (Material-3-Fensterklassen). */
enum class NavLayout {
    /** Kompakt (< 600 dp, Hochformat-Telefon, schmaler Split-Screen): untere Leiste. */
    BOTTOM_BAR,
    /** Mittel (600–839 dp) oder niedrige Fenster im Querformat: Leiste mit Symbolen. */
    RAIL,
    /** Breit (≥ 840 dp, Tablet quer): Seitenleiste mit Beschriftung. */
    SIDEBAR,
}

/**
 * Wählt die Navigationsform. Auch Android-Split-Screen und freie Fenster
 * liefern hier ihre tatsächliche Größe, nicht die des Displays.
 */
fun navLayoutFor(width: Dp, height: Dp): NavLayout = when {
    width >= 840.dp && height >= 480.dp -> NavLayout.SIDEBAR
    width >= 600.dp -> NavLayout.RAIL
    // Telefon quer / niedriges Fenster: unten wäre zu wenig Höhe übrig.
    height < 480.dp && width > height -> NavLayout.RAIL
    else -> NavLayout.BOTTOM_BAR
}

/**
 * Globale Tastenkürzel für Hardware-Tastaturen: Strg + linke Alt-Taste + 1…6
 * wechselt den Bereich. Läuft in der Activity **vor** Terminal und Desktop,
 * damit es auch dort funktioniert. Die rechte Alt-Taste (AltGr) ist
 * ausgenommen, weil sie auf deutschen Tastaturen Zeichen erzeugt.
 */
object NavigationShortcuts {
    @Volatile var handler: ((Destination) -> Unit)? = null

    fun destinationFor(keyCode: Int, metaState: Int): Destination? {
        val ctrl = metaState and KeyEvent.META_CTRL_ON != 0
        val leftAlt = metaState and KeyEvent.META_ALT_LEFT_ON != 0
        val rightAlt = metaState and KeyEvent.META_ALT_RIGHT_ON != 0
        val meta = metaState and KeyEvent.META_META_ON != 0
        if (!ctrl || !leftAlt || rightAlt || meta) return null
        if (keyCode !in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9) return null
        return Destination.entries.getOrNull(keyCode - KeyEvent.KEYCODE_1)
    }

    /** @return true, wenn das Ereignis ein Navigationskürzel war (Drücken und Loslassen). */
    fun dispatch(event: KeyEvent): Boolean {
        val target = destinationFor(event.keyCode, event.metaState) ?: return false
        val h = handler ?: return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) h(target)
        return true
    }

    fun label(destination: Destination): String = "Strg+Alt+${destination.ordinal + 1}"
}

/** Seitenleiste für breite Fenster: Marke, Bereiche mit Kürzel, Fußbereich. */
@Composable
fun SideNavigation(
    current: Destination,
    onSelect: (Destination) -> Unit,
    modifier: Modifier = Modifier,
    footer: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier
            .width(248.dp)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = Spacing.m, vertical = Spacing.l),
    ) {
        Row(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(Spacing.l))
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            Destination.entries.forEach { d ->
                SideNavigationItem(d, selected = d == current, onClick = { onSelect(d) })
            }
        }
        if (footer != null) {
            Spacer(Modifier.height(Spacing.m))
            footer()
        }
    }
}

@Composable
private fun SideNavigationItem(destination: Destination, selected: Boolean, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    val label = stringResource(destination.label)
    val content = if (selected) AetherPalette.TextPrimary else AetherPalette.TextSecondary
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (selected) AetherPalette.Surface3 else AetherPalette.Black)
            .focusRing(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Icon(destination.icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = content, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${destination.ordinal + 1}", style = AetherText.MonoSmall, color = AetherPalette.TextTertiary)
    }
}

/** Symbolleiste für mittlere Fenster und Querformat-Telefone. */
@Composable
fun RailNavigation(current: Destination, onSelect: (Destination) -> Unit, modifier: Modifier = Modifier) {
    val colors = NavigationRailItemDefaults.colors(
        selectedIconColor = AetherPalette.TextPrimary,
        selectedTextColor = AetherPalette.TextPrimary,
        indicatorColor = AetherPalette.Surface4,
        unselectedIconColor = AetherPalette.TextSecondary,
        unselectedTextColor = AetherPalette.TextSecondary,
    )
    NavigationRail(modifier, containerColor = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxHeight().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterVertically),
        ) {
            Destination.entries.forEach { d ->
                // Volle Bezeichnung für Screenreader, sichtbar die Kurzform.
                val label = stringResource(d.label)
                NavigationRailItem(
                    selected = d == current,
                    onClick = { onSelect(d) },
                    icon = { Icon(d.icon, contentDescription = label) },
                    label = { Text(stringResource(d.shortLabel), maxLines = 1) },
                    colors = colors,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
        }
    }
}

/** Untere Leiste für kompakte Fenster; Beschriftung nur am gewählten Bereich. */
@Composable
fun BottomNavigation(current: Destination, onSelect: (Destination) -> Unit, modifier: Modifier = Modifier) {
    val colors = NavigationBarItemDefaults.colors(
        selectedIconColor = AetherPalette.TextPrimary,
        selectedTextColor = AetherPalette.TextPrimary,
        indicatorColor = AetherPalette.Surface4,
        unselectedIconColor = AetherPalette.TextSecondary,
        unselectedTextColor = AetherPalette.TextSecondary,
    )
    NavigationBar(modifier, containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
        Destination.entries.forEach { d ->
            val label = stringResource(d.label)
            NavigationBarItem(
                selected = d == current,
                onClick = { onSelect(d) },
                icon = { Icon(d.icon, contentDescription = label) },
                label = { Text(stringResource(d.shortLabel), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                alwaysShowLabel = false,
                colors = colors,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
        }
    }
}

/** Fußbereich der Seitenleiste: aktive Instanz mit Zustand. */
@Composable
fun SidebarStatus(title: String, detail: String, tone: Tone, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.medium
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AetherPalette.Surface1)
            .focusRing(shape)
            .pointerHoverIcon(PointerIcon.Hand)
            .selectable(selected = false, role = Role.Button, onClick = onClick)
            .padding(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { StatusDot(tone) }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = AetherPalette.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Preview(name = "Seitenleiste", widthDp = 248, heightDp = 640)
@Composable
internal fun SideNavigationPreview() = AetherPreview {
    SideNavigation(Destination.DASHBOARD, {}, footer = { SidebarStatus("Arch Linux ARM", "Läuft · 2 Terminals", Tone.ACTIVE) {} })
}

@Preview(name = "Leiste", widthDp = 96, heightDp = 560)
@Composable
internal fun RailNavigationPreview() = AetherPreview { RailNavigation(Destination.FILES, {}) }

@Preview(name = "Untere Leiste", widthDp = 400)
@Composable
internal fun BottomNavigationPreview() = AetherPreview { BottomNavigation(Destination.TERMINAL, {}) }
