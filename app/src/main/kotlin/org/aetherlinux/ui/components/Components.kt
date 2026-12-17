package org.aetherlinux.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.aetherlinux.ui.theme.AetherIcons
import org.aetherlinux.ui.theme.AetherPalette
import org.aetherlinux.ui.theme.AetherText
import org.aetherlinux.ui.theme.AetherPreview
import org.aetherlinux.ui.theme.Spacing

/**
 * Sichtbarer Fokusrahmen für Tastaturbedienung. Muss **vor** dem fokussier-
 * baren Modifier (`clickable`, `focusable`) stehen, damit er dessen Zustand sieht.
 */
fun Modifier.focusRing(shape: Shape, width: Dp = 2.dp): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    this
        .onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(width, AetherPalette.TextPrimary, shape) else Modifier)
}

/** Klickbare Fläche mit Fokusrahmen, Hand-Zeiger für Maus/Trackpad und Rolle. */
fun Modifier.interactive(
    shape: Shape,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClick: () -> Unit,
): Modifier = this
    .clip(shape)
    .focusRing(shape)
    .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
    .clickable(enabled = enabled, role = role, onClick = onClick)

/** Zustände ohne Farbe: unterscheidbar an der Form des Punktes. */
enum class Tone {
    /** Läuft (gefüllter Punkt). */
    ACTIVE,
    /** Bereit/gestoppt (leerer Ring). */
    IDLE,
    /** Im Übergang (halb gefüllt). */
    BUSY,
    /** Fehler/Hinweis (Warndreieck). */
    ATTENTION,
}

@Composable
fun StatusDot(tone: Tone, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    val color = when (tone) {
        Tone.ACTIVE, Tone.BUSY, Tone.ATTENTION -> AetherPalette.TextPrimary
        Tone.IDLE -> AetherPalette.TextTertiary
    }
    if (tone == Tone.ATTENTION) {
        Icon(AetherIcons.Warning, contentDescription = null, tint = color, modifier = modifier.size(size + 4.dp))
        return
    }
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2
        val stroke = 1.5.dp.toPx()
        when (tone) {
            Tone.ACTIVE -> drawCircle(color, r)
            Tone.IDLE -> drawCircle(color, r - stroke / 2, style = Stroke(stroke))
            Tone.BUSY -> {
                drawCircle(color, r - stroke / 2, style = Stroke(stroke))
                drawArc(color, 90f, 180f, useCenter = true, topLeft = Offset.Zero, size = this.size)
            }
            Tone.ATTENTION -> Unit
        }
    }
}

/** Status als Pille: Punkt + Text, umrandet. */
@Composable
fun StatusChip(tone: Tone, text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .padding(horizontal = Spacing.m, vertical = Spacing.xs + Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        StatusDot(tone, size = 8.dp)
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** Grundfläche aller Inhaltsblöcke: Ebene 1, Haarlinie, große Rundung. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    padding: Dp = Spacing.l,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val base = modifier
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerLow)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
    val clickable = if (onClick != null) {
        base.interactive(shape, onClick = onClick).let { m -> if (onClickLabel != null) m.semantics { contentDescription = onClickLabel } else m }
    } else {
        base
    }
    Column(clickable.padding(padding), verticalArrangement = Arrangement.spacedBy(Spacing.m), content = content)
}

/**
 * Karte im Panel-Stil (Ebene 1, Haarlinie) für Inhalte, die ihre eigene
 * Innenabstände setzen – Ersatz für `Card` in älteren Bildschirmen.
 */
@Composable
fun AetherCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.material3.Card(
        modifier,
        shape = MaterialTheme.shapes.large,
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content,
    )
}

/** Abschnittsüberschrift in Versalien mit optionaler Aktion rechts. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text.uppercase(),
            style = AetherText.Overline,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).semantics { contentDescription = text },
        )
        trailing?.invoke(this)
    }
}

/** Dünner Füllstandsbalken (z. B. Speicher); [fraction] 0..1. */
@Composable
fun Meter(fraction: Float, modifier: Modifier = Modifier) {
    val f = fraction.coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        val h = size.height
        drawLine(AetherPalette.Surface4, Offset(h / 2, h / 2), Offset(size.width - h / 2, h / 2), h, StrokeCap.Round)
        if (f > 0f) {
            val end = (h / 2 + (size.width - h) * f)
            drawLine(AetherPalette.TextPrimary, Offset(h / 2, h / 2), Offset(end, h / 2), h, StrokeCap.Round)
        }
    }
}

/** Kennzahl-Kachel: Bezeichnung, großer Wert, Detail, optional Balken. */
@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    detail: String? = null,
    fraction: Float? = null,
    onClick: (() -> Unit)? = null,
) {
    Panel(modifier, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Text(label.uppercase(), style = AetherText.Overline, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Text(value, style = AetherText.Metric, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (fraction != null) Meter(fraction)
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Zeile „Bezeichnung – Wert“, Wert optional in Monospace. */
@Composable
fun KeyValue(key: String, value: String, modifier: Modifier = Modifier, mono: Boolean = false) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.l), verticalAlignment = Alignment.Top) {
        Text(key, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(min = 96.dp, max = 180.dp))
        Text(
            value,
            style = if (mono) AetherText.Mono else MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Schnellaktion: Symbol und Beschriftung, als Kachel; tastatur- und mausbedienbar. */
@Composable
fun QuickAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    detail: String? = null,
) {
    val shape = MaterialTheme.shapes.medium
    val content = if (enabled) MaterialTheme.colorScheme.onSurface else AetherPalette.Disabled
    Row(
        modifier
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .interactive(shape, enabled = enabled, onClick = onClick)
            .padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Kopfzeile einer Seite: Titel, Untertitel, Aktionen rechts. */
@Composable
fun PageHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigation: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        navigation?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (actions != null) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Leerer Zustand mit Erklärung und optionaler Aktion. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(vertical = Spacing.xxl, horizontal = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Box(
            Modifier.size(56.dp).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) {
            Spacer(Modifier.height(Spacing.xs))
            action()
        }
    }
}

/** Hinweis- oder Fehlerzeile innerhalb einer Seite; monochrom mit Symbol. */
@Composable
fun InlineMessage(
    text: String,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.ATTENTION,
    action: (@Composable () -> Unit)? = null,
) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (tone == Tone.ATTENTION) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline),
    ) {
        Row(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            StatusDot(tone)
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            action?.invoke()
        }
    }
}

/** Monochrome Kachel mit Symbol (z. B. Dateityp, Instanz) in fester Größe. */
@Composable
fun IconBadge(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size / 4)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, modifier = Modifier.size(size * 0.5f)) }
}

// ---------------------------------------------------------------- Vorschauen

@Preview(name = "Status", backgroundColor = 0xFF000000, showBackground = true)
@Composable
internal fun StatusPreview() = AetherPreview {
    Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        StatusChip(Tone.ACTIVE, "Läuft")
        StatusChip(Tone.IDLE, "Gestoppt")
        StatusChip(Tone.BUSY, "Startet")
        StatusChip(Tone.ATTENTION, "Fehler")
    }
}

@Preview(name = "Kennzahl", backgroundColor = 0xFF000000, showBackground = true, widthDp = 280)
@Composable
internal fun MetricPreview() = AetherPreview {
    MetricTile("Arbeitsspeicher", "412 MB", Modifier.padding(Spacing.l), icon = AetherIcons.Memory, detail = "von 7,6 GB · 5,1 GB frei", fraction = 0.33f)
}

@Preview(name = "Schnellaktion", backgroundColor = 0xFF000000, showBackground = true, widthDp = 320)
@Composable
internal fun QuickActionPreview() = AetherPreview {
    Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        QuickAction(AetherIcons.Terminal, "Terminal öffnen", {}, detail = "als aether")
        QuickAction(AetherIcons.Desktop, "Desktop starten", {}, enabled = false, detail = "Instanz nicht bereit")
    }
}

@Preview(name = "Panel und Meldung", backgroundColor = 0xFF000000, showBackground = true, widthDp = 420)
@Composable
internal fun PanelPreview() = AetherPreview {
    Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        SectionLabel("System")
        Panel {
            KeyValue("Distribution", "Arch Linux ARM")
            KeyValue("Architektur", "aarch64", mono = true)
            KeyValue("Pfad", "/home/aether", mono = true)
        }
        InlineMessage("PRoot konnte nicht gestartet werden.")
        EmptyState(AetherIcons.Instances, "Keine Instanz", "Lege eine Linux-Instanz an, um zu beginnen.")
    }
}
