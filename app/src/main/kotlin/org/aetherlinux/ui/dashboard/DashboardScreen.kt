package org.aetherlinux.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.aetherlinux.engine.desktop.DesktopState
import org.aetherlinux.engine.desktop.DisplayMode
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.linux.InstanceManager.Companion.formatBytes
import org.aetherlinux.linux.InstanceStatus
import org.aetherlinux.storage.StorageStats
import org.aetherlinux.ui.DeviceInfo
import org.aetherlinux.ui.BatteryLevel
import org.aetherlinux.ui.DeviceMemory
import org.aetherlinux.ui.components.EmptyState
import org.aetherlinux.ui.components.IconBadge
import org.aetherlinux.ui.components.InlineMessage
import org.aetherlinux.ui.components.KeyValue
import org.aetherlinux.ui.components.Meter
import org.aetherlinux.ui.components.MetricTile
import org.aetherlinux.ui.components.PageHeader
import org.aetherlinux.ui.components.Panel
import org.aetherlinux.ui.components.QuickAction
import org.aetherlinux.ui.components.SectionLabel
import org.aetherlinux.ui.components.StatusChip
import org.aetherlinux.ui.components.StatusDot
import org.aetherlinux.ui.components.Tone
import org.aetherlinux.ui.components.interactive
import org.aetherlinux.ui.theme.AetherIcons
import org.aetherlinux.ui.theme.AetherPreview
import org.aetherlinux.ui.theme.AetherText
import org.aetherlinux.ui.theme.Spacing

/** Navigation und Befehle, die die Übersicht auslösen kann. */
class DashboardActions(
    val onSelectInstance: (String) -> Unit = {},
    val onStartInstance: (String) -> Unit = {},
    val onStopInstance: (String) -> Unit = {},
    val onOpenTerminal: (asRoot: Boolean) -> Unit = {},
    val onOpenSession: (Int) -> Unit = {},
    val onShowTerminals: () -> Unit = {},
    val onOpenDesktop: () -> Unit = {},
    val onStartDesktop: () -> Unit = {},
    val onStopDesktop: () -> Unit = {},
    val onOpenFiles: () -> Unit = {},
    val onOpenInstance: (String) -> Unit = {},
    val onCreateInstance: () -> Unit = {},
    /** Unvollständige Installation im Assistenten fortsetzen. */
    val onResumeSetup: (String) -> Unit = {},
)

@Composable
fun DashboardScreen(viewModel: DashboardViewModel, actions: DashboardActions, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    DashboardContent(state, actions, modifier)
}

/** Zustandslose Übersicht; ordnet sich nach verfügbarer Breite in 1–3 Spalten. */
@Composable
fun DashboardContent(state: DashboardUiState, actions: DashboardActions, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        val medium = maxWidth >= 560.dp
        val horizontal = if (medium) Spacing.xxl else Spacing.l
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = horizontal, vertical = Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Column(
            Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.xl),
          ) {
            PageHeader(
                title = "Übersicht",
                subtitle = state.device?.let { "${it.model} · Android ${it.android}" },
                actions = { if (state.instances.size > 1) InstanceSwitcher(state, actions.onSelectInstance) },
            )
            val active = state.active
            if (!state.loaded) {
                Text("Lade …", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (active == null) {
                Panel(Modifier.fillMaxWidth()) {
                    EmptyState(
                        AetherIcons.Instances,
                        "Noch keine Linux-Instanz",
                        "Der Einrichtungsassistent prüft das Gerät und installiert Arch Linux ARM aus der offiziellen Quelle – ohne Terminal-Befehle.",
                        action = { Button(onClick = actions.onCreateInstance) { Text("Instanz anlegen") } },
                    )
                }
                RuntimePanel(state, Modifier.fillMaxWidth())
            } else {
                ActiveInstancePanel(active, state, actions)
                Metrics(state, columns = if (wide) 4 else 2, actions)
                QuickActions(state, active, actions, columns = if (wide) 3 else if (medium) 2 else 1)
                Columns(if (wide) 2 else 1) { m ->
                    listOf<@Composable () -> Unit>(
                        { SessionsPanel(state, actions, m) },
                        {
                            Column(m, verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
                                SystemPanel(state, Modifier.fillMaxWidth())
                                RuntimePanel(state, Modifier.fillMaxWidth())
                            }
                        },
                    )
                }
            }
          }
        }
    }
}

/** Verteilt Elemente auf gleich breite Spalten (zeilenweise). */
@Composable
private fun Columns(columns: Int, gap: Dp = Spacing.l, items: @Composable (Modifier) -> List<@Composable () -> Unit>) {
    val cells = items(Modifier.fillMaxWidth())
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        cells.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { cell -> Box(Modifier.weight(1f)) { cell() } }
                repeat(columns - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun InstanceSwitcher(state: DashboardUiState, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(state.active?.name ?: "Instanz", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            state.instances.forEach { i ->
                DropdownMenuItem(
                    text = { Text(i.name) },
                    leadingIcon = { StatusDot(i.tone()) },
                    onClick = { open = false; onSelect(i.id) },
                )
            }
        }
    }
}

fun InstanceSummary.tone(): Tone = when {
    state == InstanceState.BROKEN -> Tone.ATTENTION
    state == InstanceState.INSTALLING || setupPhase != null -> Tone.BUSY
    status == InstanceStatus.RUNNING -> Tone.ACTIVE
    status == InstanceStatus.STARTING || status == InstanceStatus.STOPPING || status == InstanceStatus.BUSY -> Tone.BUSY
    else -> Tone.IDLE
}

fun InstanceSummary.statusText(): String = when {
    state == InstanceState.BROKEN -> "Fehlerhaft"
    state == InstanceState.NOT_INSTALLED -> "Nicht installiert"
    state == InstanceState.INSTALLING || setupPhase != null -> "Installation"
    else -> when (status) {
        InstanceStatus.STOPPED -> "Gestoppt"
        InstanceStatus.STARTING -> "Startet"
        InstanceStatus.RUNNING -> "Läuft"
        InstanceStatus.STOPPING -> "Stoppt"
        InstanceStatus.BUSY -> "Sicherung läuft"
    }
}

fun DesktopState.label(): String = when (this) {
    DesktopState.Stopped -> "Gestoppt"
    DesktopState.Starting -> "Startet"
    is DesktopState.Running -> "Läuft"
    DesktopState.Stopping -> "Stoppt"
    is DesktopState.Failed -> "Fehler"
}

fun DesktopState.tone(): Tone = when (this) {
    DesktopState.Stopped -> Tone.IDLE
    DesktopState.Starting, DesktopState.Stopping -> Tone.BUSY
    is DesktopState.Running -> Tone.ACTIVE
    is DesktopState.Failed -> Tone.ATTENTION
}

@Composable
private fun ActiveInstancePanel(active: InstanceSummary, state: DashboardUiState, actions: DashboardActions) {
    Panel(Modifier.fillMaxWidth(), padding = Spacing.xl) {
        // Schmale Fenster: Zustand unter den Namen, damit der Name nicht abgeschnitten wird.
        val narrow = LocalWindowInfo.current.containerSize.width.let { with(LocalDensity.current) { it.toDp() } } < 520.dp
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
            IconBadge(AetherIcons.Instances, size = 48.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                Text("AKTIVE INSTANZ", style = AetherText.Overline, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(active.name, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(
                        state.system?.title ?: active.distribution,
                        state.system?.architecture,
                        "Benutzer " + (active.defaultUser ?: "root"),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (narrow) StatusChip(active.tone(), active.statusText(), Modifier.padding(top = Spacing.xs))
            }
            if (!narrow) StatusChip(active.tone(), active.statusText())
        }
        active.setupPhase?.let { phase ->
            Text(phase, style = MaterialTheme.typography.bodyMedium)
            active.setupFraction?.let { Meter(it) }
        }
        if (active.state == InstanceState.BROKEN) {
            InlineMessage(
                active.lastError ?: "Die Installation ist unvollständig.",
                action = { TextButton(onClick = { actions.onResumeSetup(active.id) }) { Text("Assistent öffnen") } },
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            val ready = active.state == InstanceState.READY && !active.busy
            when (active.status) {
                InstanceStatus.RUNNING, InstanceStatus.STARTING ->
                    OutlinedButton(onClick = { actions.onStopInstance(active.id) }, enabled = ready && active.status == InstanceStatus.RUNNING) {
                        Icon(AetherIcons.Stop, null, Modifier.size(18.dp))
                        Text("Stoppen", Modifier.padding(start = Spacing.s))
                    }
                else -> Button(onClick = { actions.onStartInstance(active.id) }, enabled = ready) {
                    Icon(AetherIcons.Play, null, Modifier.size(18.dp))
                    Text("Starten", Modifier.padding(start = Spacing.s))
                }
            }
            TextButton(onClick = { actions.onOpenInstance(active.id) }) { Text("Details und Sicherungen") }
        }
    }
}

@Composable
private fun Metrics(state: DashboardUiState, columns: Int, actions: DashboardActions) {
    val memory = state.memory
    val storage = state.storage
    val desktop = state.desktop
    val running = state.activeSessions.count { it.running }
    Columns(columns) { m ->
        listOf(
            {
                MetricTile(
                    "Arbeitsspeicher",
                    formatBytes(memory?.instanceBytes ?: 0),
                    m,
                    icon = AetherIcons.Memory,
                    // Wert und Balken: nur die Linux-Instanz; das Gerät (alle Apps) steht getrennt daneben.
                    detail = memory?.let {
                        "Linux-Instanz, ${it.instanceProcesses} Prozesse · Gerät (alle Apps): ${formatBytes(it.device.availableBytes)} frei von ${formatBytes(it.device.totalBytes)}"
                    },
                    fraction = memory?.takeIf { it.device.totalBytes > 0 }?.let { it.instanceBytes.toFloat() / it.device.totalBytes },
                )
            },
            {
                MetricTile(
                    "Speicherplatz",
                    storage?.let { formatBytes(it.availableBytes) } ?: "–",
                    m,
                    icon = AetherIcons.Storage,
                    detail = storage?.let { "frei von ${formatBytes(it.totalBytes)}" },
                    fraction = storage?.takeIf { it.totalBytes > 0 }?.let { 1f - it.availableBytes.toFloat() / it.totalBytes },
                )
            },
            {
                MetricTile(
                    "Terminals",
                    "${state.activeSessions.size}",
                    m,
                    icon = AetherIcons.Terminal,
                    detail = "$running laufend · ${state.sessions.size} insgesamt",
                    onClick = { state.activeSessions.firstOrNull()?.let { actions.onOpenSession(it.id) } ?: actions.onShowTerminals() },
                )
            },
            {
                MetricTile(
                    "Desktop",
                    desktop.state.label(),
                    m,
                    icon = AetherIcons.Desktop,
                    detail = when (val d = desktop.state) {
                        is DesktopState.Running -> "${d.mode.width}×${d.mode.height} · ${desktop.user ?: ""}".trimEnd(' ', '·')
                        is DesktopState.Failed -> d.reason
                        else -> if (desktop.instanceId != null && desktop.instanceId != state.active?.id) "andere Instanz" else "nicht gestartet"
                    },
                    onClick = actions.onOpenDesktop,
                )
            },
        )
    }
}

@Composable
private fun QuickActions(state: DashboardUiState, active: InstanceSummary, actions: DashboardActions, columns: Int) {
    val ready = active.state == InstanceState.READY && !active.busy
    val desktopRunning = state.desktop.state is DesktopState.Running || state.desktop.state == DesktopState.Starting
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SectionLabel("Schnellaktionen")
        Columns(columns, gap = Spacing.s) { m ->
            listOf(
                { QuickAction(AetherIcons.Terminal, "Terminal öffnen", { actions.onOpenTerminal(false) }, m, enabled = ready, detail = "als ${active.defaultUser ?: "root"}") },
                { QuickAction(AetherIcons.Terminal, "Root-Terminal", { actions.onOpenTerminal(true) }, m, enabled = ready, detail = "als root") },
                {
                    if (desktopRunning) {
                        QuickAction(AetherIcons.Stop, "Desktop beenden", actions.onStopDesktop, m, detail = "alle Desktop-Prozesse enden")
                    } else {
                        QuickAction(AetherIcons.Desktop, "KDE Plasma starten", actions.onStartDesktop, m, enabled = ready, detail = "im Bereich Desktop")
                    }
                },
                { QuickAction(AetherIcons.Folder, "Dateien", actions.onOpenFiles, m, enabled = ready, detail = "Linux-Dateisystem durchsuchen") },
                { QuickAction(AetherIcons.Backup, "Sicherungen", { actions.onOpenInstance(active.id) }, m, detail = "erstellen, prüfen, wiederherstellen") },
                { QuickAction(AetherIcons.Instances, "Neue Instanz", actions.onCreateInstance, m, detail = "Distribution wählen") },
            )
        }
    }
}

@Composable
private fun SessionsPanel(state: DashboardUiState, actions: DashboardActions, modifier: Modifier) {
    Panel(modifier) {
        SectionLabel("Laufende Sessions") {
            Text("${state.sessions.size}", style = AetherText.MonoSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val desktop = state.desktop
        if (state.sessions.isEmpty() && desktop.state == DesktopState.Stopped) {
            Text("Keine Terminal- oder Desktop-Sitzung aktiv.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (desktop.state != DesktopState.Stopped) {
            SessionRow(AetherIcons.Desktop, "Desktop", listOfNotNull(desktop.instanceId, desktop.user, desktop.state.label()).joinToString(" · "), desktop.state.tone(), actions.onOpenDesktop)
        }
        state.sessions.forEachIndexed { index, s ->
            if (index > 0 || desktop.state != DesktopState.Stopped) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val instanceName = state.instances.firstOrNull { it.id == s.instanceId }?.name ?: s.instanceId
            SessionRow(
                AetherIcons.Terminal,
                "#${s.id}  ${s.title}",
                "${s.user} · $instanceName · ${if (s.running) "läuft" else "beendet"}",
                if (s.running) Tone.ACTIVE else Tone.IDLE,
            ) { actions.onOpenSession(s.id) }
        }
    }
}

@Composable
private fun SessionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, detail: String, tone: Tone, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).interactive(MaterialTheme.shapes.small, onClick = onClick).padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        StatusDot(tone)
    }
}

@Composable
private fun SystemPanel(state: DashboardUiState, modifier: Modifier) {
    Panel(modifier) {
        SectionLabel("Distribution")
        val sys = state.system
        when {
            sys != null -> {
                KeyValue("System", sys.title)
                sys.version?.let { KeyValue("Version", it, mono = true) }
                KeyValue("Architektur", sys.architecture ?: "unbekannt", mono = true)
                sys.packageManager?.let { KeyValue("Pakete", it, mono = true) }
                if (!sys.supported) Text("Erkannt, aber in Aether noch nicht vollständig unterstützt.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.systemError != null -> InlineMessage("Distribution nicht lesbar: ${state.systemError}")
            state.active?.state == InstanceState.READY -> Text("Wird gelesen …", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> Text("Verfügbar, sobald die Installation abgeschlossen ist.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RuntimePanel(state: DashboardUiState, modifier: Modifier) {
    val rt = state.runtime
    Panel(modifier) {
        SectionLabel("Runtime") {
            if (rt != null) {
                StatusChip(
                    when (rt.available) { true -> Tone.ACTIVE; false -> Tone.ATTENTION; null -> Tone.BUSY },
                    when (rt.available) { true -> "Bereit"; false -> "Nicht verfügbar"; null -> "Prüfe" },
                )
            }
        }
        if (rt != null) {
            KeyValue("Engine", rt.id, mono = true)
            rt.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        ResourceRows(state)
        // Nur Messwerte: Gesamt-CPU des Geräts (/proc/stat) und Akkuverbrauch je App sperrt Android für Apps.
        KeyValue("CPU (Gast)", state.cpuPercent?.let { "$it % eines Kerns" } ?: "nicht gemessen", mono = false)
        KeyValue("Akku", state.battery?.let { "${it.percent} %" + if (it.charging) " · lädt" else "" } ?: "nicht verfügbar", mono = false)
        state.device?.let { d ->
            KeyValue("Android", "${d.android} (API ${d.sdk})")
            KeyValue("Kernel", d.kernel, mono = true)
            KeyValue("ABI", d.abi, mono = true)
        }
    }
}

/**
 * Messwerte zu Speicher und Prozessen (ADR-046), getrennt nach Gerät, App und Linux-Instanz.
 * Werte, die Android nicht liefert, erscheinen als „nicht lesbar“ statt geschätzt.
 */
@Composable
private fun ResourceRows(state: DashboardUiState) {
    val res = state.resources
    val mem = state.memory
    mem?.let { m ->
        KeyValue("RAM Gerät (alle Apps)", "${formatBytes(m.device.totalBytes - m.device.availableBytes)} von ${formatBytes(m.device.totalBytes)} belegt" + if (m.device.low) " · Android meldet Speichermangel" else "", mono = false)
    }
    KeyValue(
        "Swap Gerät (alle Apps)",
        res?.swapUsedBytes?.let { "${formatBytes(it)} von ${formatBytes(res.swapTotalBytes ?: 0)} belegt" } ?: "nicht lesbar",
        mono = false,
    )
    KeyValue("Aether-App (PSS)", res?.appPssBytes?.let(::formatBytes) ?: "nicht lesbar", mono = false)
    mem?.byRole?.forEach { (role, v) -> KeyValue("Linux: ${role.title}", "${v.first} Prozesse · ${formatBytes(v.second)}", mono = false) }
    KeyValue(
        "Prozesse der App",
        res?.uidProcesses?.let { "$it (App, PRoot, Linux)" } ?: "nicht lesbar",
        mono = false,
    )
    state.runtime?.let {
        Text(
            "Android beendet Kindprozesse aller Apps zusammen ab ${it.processLimit} (Standardwert des Phantom-Process-Killers, " +
                "nicht vom Gerät gelesen); auf Android 14+ in den Entwickleroptionen abschaltbar.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    res?.nprocLimit?.let { KeyValue("Kernel-Limit Prozesse", it, mono = true) }
    res?.oomScoreAdj?.let { KeyValue("oom_score_adj", "$it", mono = true) }
    state.desktop.backend?.let { KeyValue("Desktop-Backend", it, mono = false) }
    state.desktop.renderer?.let { KeyValue("Renderer", it, mono = false) }
    (state.desktop.state as? DesktopState.Running)?.let { KeyValue("Auflösung (Start)", "${it.mode.width}×${it.mode.height}", mono = true) }
    if (state.terminations.isNotEmpty()) {
        Text("Erkannte Beendigungen", style = MaterialTheme.typography.labelLarge)
        state.terminations.take(8).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

// ---------------------------------------------------------------- Vorschauen
// Beispielwerte nur für Vorschauen und UI-Tests; die App zeigt Messwerte.

internal val PreviewDashboardState = DashboardUiState(
    loaded = true,
    instances = listOf(
        InstanceSummary("arch-1", "Arch Linux ARM", InstanceState.READY, InstanceStatus.RUNNING, "aether", "Arch Linux ARM", busy = false),
        InstanceSummary("arch-2", "Werkstatt", InstanceState.READY, InstanceStatus.STOPPED, null, "Arch Linux ARM", busy = false),
    ),
    active = InstanceSummary("arch-1", "Arch Linux ARM", InstanceState.READY, InstanceStatus.RUNNING, "aether", "Arch Linux ARM", busy = false),
    system = SystemSummary("Arch Linux ARM", "Arch Linux ARM", null, "aarch64", supported = true, packageManager = "pacman"),
    runtime = RuntimeSummary("proot", available = true, reason = null, trackedProcesses = 7, processLimit = 32),
    memory = MemorySummary(DeviceMemory(8L shl 30, 5L shl 30, low = false), 412L shl 20, 9),
    storage = StorageStats(availableBytes = 71L shl 30, totalBytes = 116L shl 30),
    cpuPercent = 12,
    battery = BatteryLevel(64, charging = false),
    device = DeviceInfo("Amazon Tablet", "16", 36, "arm64-v8a", "6.6.30-android15"),
    sessions = listOf(
        SessionSummary(1, "aether", "arch-1", "aether", running = true),
        SessionSummary(2, "root", "arch-1", "root", running = true),
        SessionSummary(3, "htop", "arch-1", "aether", running = false),
    ),
    desktop = DesktopSummary(DesktopState.Running(DisplayMode(1920, 1200, 1.5f)), "arch-1", "aether"),
)

@Preview(name = "Übersicht – Tablet quer", widthDp = 1100, heightDp = 1000)
@Composable
internal fun DashboardWidePreview() = AetherPreview { DashboardContent(PreviewDashboardState, DashboardActions()) }

@Preview(name = "Übersicht – Telefon", widthDp = 400, heightDp = 1600)
@Composable
internal fun DashboardCompactPreview() = AetherPreview { DashboardContent(PreviewDashboardState, DashboardActions()) }

@Preview(name = "Übersicht – leer", widthDp = 700, heightDp = 900)
@Composable
internal fun DashboardEmptyPreview() = AetherPreview {
    DashboardContent(DashboardUiState(loaded = true, runtime = RuntimeSummary("proot", null, null, 0, 32)), DashboardActions())
}
