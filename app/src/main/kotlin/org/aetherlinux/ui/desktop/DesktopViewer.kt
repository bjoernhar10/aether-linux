package org.aetherlinux.ui.desktop

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.aetherlinux.desktop.AppManager
import org.aetherlinux.desktop.DesktopManager
import org.aetherlinux.desktop.DesktopSettings
import org.aetherlinux.desktop.DesktopSettingsStore
import org.aetherlinux.desktop.GraphicsMode
import org.aetherlinux.desktop.TouchMode
import org.aetherlinux.engine.desktop.DesktopState
import org.aetherlinux.engine.desktop.DisplayMode
import org.aetherlinux.engine.desktop.vnc.Keysyms
import org.aetherlinux.ui.theme.AetherIcons

/**
 * Desktop-Viewer mit Werkzeugleiste (ADR-045): Vollbild, Tastatur, Eingabemodus, Auflösung, Zoom,
 * Grafikmodus, Audio, Neustart, Beenden. Im Vollbild lässt sich die Leiste ausblenden; die
 * Verbindung wird nach einer Trennung automatisch wieder aufgebaut, solange die Sitzung läuft.
 */
@Composable
internal fun ViewerPane(
    manager: DesktopManager,
    apps: AppManager,
    active: DesktopManager.Active,
    settings: DesktopSettings,
    settingsStore: DesktopSettingsStore,
    fullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    modeFor: (Int, Int) -> DisplayMode,
    currentMode: () -> DisplayMode,
) {
    var status by remember { mutableStateOf<VncConnection.Status>(VncConnection.Status.Connecting) }
    var view by remember { mutableStateOf<DesktopView?>(null) }
    var showToolbar by remember { mutableStateOf(true) }
    var mouseCapture by remember { mutableStateOf(false) }
    var sticky by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var frameSize by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val muted by manager.audioMuted.collectAsStateWithLifecycle()
    val sessionState by active.session.state.collectAsStateWithLifecycle()
    val password = active.session.password

    fun reconnect() {
        password?.let { view?.connect(active.session.socketFile, it) }
    }

    // Wiederverbindung: nach Trennung mit wachsender Pause (1 s … 10 s), solange die Sitzung läuft,
    // höchstens MAX_RECONNECTS Mal in Folge (keine Endlosschleife) – danach nur per Knopf.
    LaunchedEffect(status, sessionState) {
        when (status) {
            is VncConnection.Status.Connected -> attempt = 0
            is VncConnection.Status.Disconnected -> if (sessionState is DesktopState.Running && attempt < MAX_RECONNECTS) {
                delay(minOf(10_000L, 1_000L shl minOf(attempt, 4)))
                attempt++
                reconnect()
            }
            VncConnection.Status.Connecting -> Unit
        }
    }
    // Rückkehr aus einer anderen App: getrennte Verbindung sofort neu aufbauen.
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        if (status is VncConnection.Status.Disconnected && sessionState is DesktopState.Running) reconnect()
    }

    Column(Modifier.fillMaxSize()) {
        if (!fullscreen || showToolbar) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolButton(
                    if (fullscreen) AetherIcons.FullscreenExit else AetherIcons.Fullscreen,
                    if (fullscreen) "Fenster" else "Vollbild",
                ) { onFullscreenChange(!fullscreen) }

                ToolMenu(AetherIcons.Apps, "Anwendungen") { close -> AppsMenuContent(apps, manager, active, close) }

                ToolMenu(AetherIcons.Keyboard, "Tastatur") { close ->
                    DropdownMenuItem(text = { Text("Bildschirmtastatur ein/aus") }, onClick = { close(); view?.toggleSoftKeyboard() })
                    CheckItem("Sondertastenleiste", settings.specialKeys) { v -> settingsStore.update { it.copy(specialKeys = v) } }
                    HorizontalDivider()
                    COMBOS.forEach { (title, keys) ->
                        DropdownMenuItem(text = { Text(title) }, onClick = { close(); view?.sendCombo(*keys) })
                    }
                }

                ToolMenu(AetherIcons.Mouse, "Eingabe") { close ->
                    RadioItem("Touch: direkt (Tippen = Klick)", settings.touchMode == TouchMode.DIRECT) {
                        close(); settingsStore.update { it.copy(touchMode = TouchMode.DIRECT) }
                    }
                    RadioItem("Touch: Trackpad (relativer Zeiger)", settings.touchMode == TouchMode.TRACKPAD) {
                        close(); settingsStore.update { it.copy(touchMode = TouchMode.TRACKPAD) }
                    }
                    HorizontalDivider()
                    CheckItem("Maus fangen (relativ, Strg+Alt gibt frei)", mouseCapture) { mouseCapture = it; close() }
                }

                ToolMenu(AetherIcons.Resolution, frameSize?.let { "${it.first}×${it.second}" } ?: "Auflösung") { close ->
                    RadioItem("An Fenster anpassen", settings.manualResolution == null) {
                        close(); settingsStore.update { it.copy(manualResolution = null, dynamicResolution = true) }
                    }
                    DesktopSettings.RESOLUTION_CHOICES.forEach { r ->
                        RadioItem("${r.first} × ${r.second}", settings.manualResolution == r) {
                            close(); settingsStore.update { it.copy(manualResolution = r) }
                        }
                    }
                }

                ToolMenu(AetherIcons.Zoom, "Zoom") { close ->
                    DropdownMenuItem(text = { Text("Eingepasst") }, onClick = { close(); view?.resetZoom() })
                    DropdownMenuItem(text = { Text("1:1 (pixelgenau)") }, onClick = { close(); view?.let { it.setZoom(it.pixelExactZoom()) } })
                    listOf(1.5f, 2f, 3f).forEach { z ->
                        DropdownMenuItem(text = { Text("${(z * 100).toInt()} %") }, onClick = { close(); view?.setZoom(z) })
                    }
                }

                ToolMenu(AetherIcons.Gpu, "Grafik") { close ->
                    GraphicsMode.entries.forEach { g ->
                        RadioItem(g.title, settings.graphics == g) { settingsStore.update { it.copy(graphics = g) } }
                    }
                    Text(
                        "Aktiv: ${if (active.options.render.key == "virgl") "VirGL" else "Software (llvmpipe)"}" +
                            (active.renderFallback?.let { " – Rückfall" } ?: "") + ". Änderung gilt nach Neustart.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                    DropdownMenuItem(text = { Text("Jetzt neu starten") }, onClick = { close(); manager.restartWith(currentMode(), settingsStore.settings.value.options()) })
                }

                if (active.options.audio) {
                    ToolButton(if (muted) AetherIcons.SpeakerOff else AetherIcons.Speaker, if (muted) "Ton aus" else "Ton an") {
                        manager.setAudioMuted(!muted)
                    }
                } else {
                    ToolMenu(AetherIcons.SpeakerOff, "Audio") { close ->
                        Text(
                            "Die Audio-Brücke war beim Start aus.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                        DropdownMenuItem(text = { Text("Audio einschalten und neu starten") }, onClick = {
                            close()
                            settingsStore.update { it.copy(audio = true) }
                            manager.restartWith(currentMode(), settingsStore.settings.value.options())
                        })
                    }
                }

                ToolButton(AetherIcons.Restart, "Neustart") { manager.restartWith(currentMode(), settingsStore.settings.value.options()) }
                ToolButton(AetherIcons.Stop, "Beenden") { onFullscreenChange(false); manager.stop() }
                if (fullscreen) ToolButton(AetherIcons.ChevronUp, "Ausblenden") { showToolbar = false }

                when (val s = status) {
                    VncConnection.Status.Connecting -> Text("Verbinde …", style = MaterialTheme.typography.bodySmall)
                    is VncConnection.Status.Disconnected -> OutlinedButton(onClick = { attempt = 0; reconnect() }) {
                        Text(
                            (if (attempt >= MAX_RECONNECTS) "Getrennt nach $attempt Versuchen – neu verbinden" else "Getrennt – neu verbinden") +
                                (s.error?.let { " ($it)" } ?: ""),
                        )
                    }
                    is VncConnection.Status.Connected -> Unit
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    DesktopView(ctx).also { v ->
                        view = v
                        v.onStatus = { status = it }
                        v.onCaptureLost = { mouseCapture = false }
                        v.onStickyChanged = { sticky = it }
                        v.onFrameSize = { w, h -> frameSize = w to h }
                        DesktopKeyRouter.attach(v)
                        password?.let { v.connect(active.session.socketFile, it) }
                        v.requestFocus()
                    }
                },
                update = { v ->
                    v.touchMode = settings.touchMode
                    v.smoothScaling = settings.quality.smooth
                    v.mouseCapture = mouseCapture
                    v.desiredSize = { w, h ->
                        when {
                            settings.manualResolution != null -> settings.manualResolution
                            settings.dynamicResolution -> modeFor(w, h).let { it.width to it.height }
                            else -> null
                        }
                    }
                    v.requestResize()
                },
                onRelease = { v ->
                    DesktopKeyRouter.detach(v)
                    v.disconnect()
                },
            )
            if (fullscreen && !showToolbar) {
                // Griff oben, um die Leiste wieder einzublenden.
                TextButton(onClick = { showToolbar = true }, modifier = Modifier.align(Alignment.TopCenter)) {
                    Icon(AetherIcons.ChevronDown, contentDescription = "Werkzeugleiste einblenden", modifier = Modifier.size(20.dp))
                }
            }
        }
        if (settings.specialKeys) SpecialKeysBar(view, sticky)
    }
}

/** Tasten, die eine Touch-Bildschirmtastatur nicht hat; Strg/Alt/Super/Umschalt rasten ein. */
@Composable
private fun SpecialKeysBar(view: DesktopView?, sticky: Set<Int>) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf("Strg" to Keysyms.CONTROL_L, "Alt" to Keysyms.ALT_L, "Super" to Keysyms.SUPER_L, "⇧" to Keysyms.SHIFT_L).forEach { (t, k) ->
            val on = k in sticky
            TextButton(onClick = { view?.toggleModifier(k) }) {
                Text(if (on) "[$t]" else t, color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SPECIAL_KEYS.forEach { (t, k) -> TextButton(onClick = { view?.pressKey(k) }) { Text(t) } }
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(" $label", style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun ToolMenu(icon: ImageVector, label: String, content: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ToolButton(icon, label) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { content { open = false } }
    }
}

@Composable
private fun RadioItem(title: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text((if (selected) "● " else "○ ") + title) }, onClick = onClick)
}

@Composable
private fun CheckItem(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    DropdownMenuItem(text = { Text((if (checked) "☑ " else "☐ ") + title) }, onClick = { onChange(!checked) })
}

/** Linux-Tastenkombinationen, die Android selbst abfängt oder die Touch-Tastaturen nicht bieten. */
private val COMBOS: List<Pair<String, IntArray>> = listOf(
    "Super (Startmenü)" to intArrayOf(Keysyms.SUPER_L),
    "Alt+Tab (Fenster wechseln)" to intArrayOf(Keysyms.ALT_L, Keysyms.TAB),
    "Alt+F4 (Fenster schließen)" to intArrayOf(Keysyms.ALT_L, Keysyms.F1 + 3),
    "Alt+Leertaste (KRunner)" to intArrayOf(Keysyms.ALT_L, ' '.code),
    "Strg+Alt+T (Konsole)" to intArrayOf(Keysyms.CONTROL_L, Keysyms.ALT_L, 't'.code),
    "Strg+Esc (Systemmonitor)" to intArrayOf(Keysyms.CONTROL_L, Keysyms.ESCAPE),
    "Strg+Alt+Entf (Abmelden)" to intArrayOf(Keysyms.CONTROL_L, Keysyms.ALT_L, Keysyms.DELETE),
    "Druck (Bildschirmfoto)" to intArrayOf(Keysyms.PRINT),
)

private val SPECIAL_KEYS: List<Pair<String, Int>> = listOf(
    "Esc" to Keysyms.ESCAPE, "Tab" to Keysyms.TAB,
    "←" to Keysyms.LEFT, "↑" to Keysyms.UP, "↓" to Keysyms.DOWN, "→" to Keysyms.RIGHT,
    "Pos1" to Keysyms.HOME, "Ende" to Keysyms.END, "Bild↑" to Keysyms.PAGE_UP, "Bild↓" to Keysyms.PAGE_DOWN,
    "Einfg" to Keysyms.INSERT, "Entf" to Keysyms.DELETE,
) + (1..12).map { "F$it" to Keysyms.F1 + it - 1 } + listOf("Druck" to Keysyms.PRINT)

private const val MAX_RECONNECTS = 6
