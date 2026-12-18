package org.aetherlinux.ui.desktop

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import org.aetherlinux.ui.components.AetherCard
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.aetherlinux.desktop.DesktopManager
import org.aetherlinux.desktop.DesktopSettings
import org.aetherlinux.desktop.DesktopSettingsStore
import org.aetherlinux.desktop.GraphicsMode
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.desktop.ResolutionLimit
import org.aetherlinux.desktop.TouchMode
import org.aetherlinux.engine.desktop.DesktopCheck
import org.aetherlinux.engine.desktop.DesktopOptions
import org.aetherlinux.engine.desktop.DesktopState
import org.aetherlinux.engine.desktop.DesktopSessionType
import org.aetherlinux.engine.desktop.DisplayMode
import org.aetherlinux.engine.desktop.DisplayModeCalculator
import org.aetherlinux.instance.Instance
import org.aetherlinux.instance.InstanceRepository
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.linux.LinuxManager

/**
 * Desktop-Bildschirm: Installation prüfen/anstoßen, Sitzung starten,
 * stoppen und neu starten, Einstellungen und – bei laufender Sitzung –
 * der integrierte VNC-Viewer, optional im Vollbild.
 */
@Composable
fun DesktopScreen(
    manager: DesktopManager,
    settingsStore: DesktopSettingsStore,
    instances: InstanceRepository,
    linux: LinuxManager,
    /** Öffnet ein Terminal mit dem Installationsskript (pacman-Ausgabe sichtbar). */
    onInstall: (instanceId: String, script: String) -> Unit,
    fullscreen: Boolean,
    onFullscreenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    /** Aus der Instanzansicht: diese Instanz wählen und KDE Plasma starten, sobald die Paketprüfung erfolgreich ist. */
    launchRequest: String? = null,
    onLaunchHandled: () -> Unit = {},
) {
    val state by manager.state.collectAsStateWithLifecycle()
    val active by manager.active.collectAsStateWithLifecycle()
    val settings by settingsStore.settings.collectAsStateWithLifecycle()
    val list by instances.instances.collectAsStateWithLifecycle()
    val ready = list.filter { it.state == InstanceState.READY }

    SystemBars(hidden = fullscreen && state is DesktopState.Running)

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.roundToPx() }
        val heightPx = with(density) { maxHeight.roundToPx() }
        val densityDpi = (density.density * 160).toInt()
        val modeFor: (Int, Int) -> DisplayMode = { w, h ->
            DisplayModeCalculator.forWindow(w.coerceAtLeast(2), h.coerceAtLeast(2), densityDpi, settings.resolution.maxPixels, settings.scale)
        }

        val running = state as? DesktopState.Running
        val session = active
        // Eine Startanforderung erledigt sich, wenn bereits ein Desktop läuft (es gibt höchstens eine Sitzung)
        // oder die Instanz nicht einsatzbereit ist.
        LaunchedEffect(launchRequest, running != null, ready.size) {
            if (launchRequest != null && (running != null || ready.none { it.id == launchRequest })) onLaunchHandled()
        }
        if (running != null && session != null) {
            ViewerPane(manager, session, settings, settingsStore, fullscreen, onFullscreenChange, modeFor) { modeFor(widthPx, heightPx) }
        } else {
            ControlPane(
                state = state,
                log = session?.session?.log?.collectAsStateWithLifecycle()?.value.orEmpty(),
                instances = ready,
                activeInstance = session?.instanceId,
                settings = settings,
                settingsStore = settingsStore,
                manager = manager,
                onInstall = onInstall,
                launchRequest = launchRequest,
                onLaunchHandled = onLaunchHandled,
                defaultUser = linux::defaultUser,
                onStart = { instance ->
                    val s = settingsStore.settings.value
                    manager.start(
                        instance.id,
                        linux.defaultUser(instance),
                        modeFor(widthPx, heightPx),
                        DesktopOptions(
                            audio = s.audio, keymap = s.keymap, frameRate = s.frameRate, animations = s.animations,
                            session = s.session, render = s.renderBackend,
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun ViewerPane(
    manager: DesktopManager,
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
    val password = active.session.password

    Column(Modifier.fillMaxSize()) {
        if (!fullscreen || showToolbar) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { onFullscreenChange(!fullscreen) }) { Text(if (fullscreen) "Vollbild beenden" else "Vollbild") }
                TextButton(onClick = { view?.toggleSoftKeyboard() }) { Text("Tastatur") }
                FilterChip(
                    selected = settings.touchMode == TouchMode.TRACKPAD,
                    onClick = {
                        settingsStore.update { it.copy(touchMode = if (it.touchMode == TouchMode.DIRECT) TouchMode.TRACKPAD else TouchMode.DIRECT) }
                    },
                    label = { Text("Trackpad-Modus") },
                )
                TextButton(onClick = { view?.resetZoom() }) { Text("Zoom 100 %") }
                TextButton(onClick = { manager.restart(currentMode()) }) { Text("Neu starten") }
                TextButton(onClick = { onFullscreenChange(false); manager.stop() }) { Text("Beenden") }
                if (fullscreen) TextButton(onClick = { showToolbar = false }) { Text("Leiste ausblenden") }
                when (val s = status) {
                    VncConnection.Status.Connecting -> Text("Verbinde …", style = MaterialTheme.typography.bodySmall)
                    is VncConnection.Status.Disconnected -> OutlinedButton(onClick = {
                        password?.let { view?.connect(active.session.socketFile, it) }
                    }) { Text("Getrennt – neu verbinden" + (s.error?.let { " ($it)" } ?: "")) }
                    is VncConnection.Status.Connected -> Unit
                }
            }
        }
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    DesktopView(ctx).also { v ->
                        view = v
                        v.onStatus = { status = it }
                        DesktopKeyRouter.attach(v)
                        password?.let { v.connect(active.session.socketFile, it) }
                        v.requestFocus()
                    }
                },
                update = { v ->
                    v.touchMode = settings.touchMode
                    v.desiredSize = { w, h ->
                        if (settings.dynamicResolution) modeFor(w, h).let { it.width to it.height } else null
                    }
                    v.requestResize()
                },
                onRelease = { v ->
                    DesktopKeyRouter.detach(v)
                    v.disconnect()
                },
            )
            if (fullscreen && !showToolbar) {
                // Kleiner Griff oben, um die Leiste wieder einzublenden.
                TextButton(onClick = { showToolbar = true }, modifier = Modifier.align(Alignment.TopCenter)) { Text("▾") }
            }
        }
    }
}

@Composable
private fun ControlPane(
    state: DesktopState,
    log: List<String>,
    instances: List<Instance>,
    activeInstance: String?,
    settings: DesktopSettings,
    settingsStore: DesktopSettingsStore,
    manager: DesktopManager,
    onInstall: (String, String) -> Unit,
    onStart: (Instance) -> Unit,
    defaultUser: (Instance) -> GuestUser,
    launchRequest: String?,
    onLaunchHandled: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(launchRequest) }
    LaunchedEffect(launchRequest) { if (launchRequest != null) selected = launchRequest }
    val instance = instances.firstOrNull { it.id == (selected ?: activeInstance) } ?: instances.firstOrNull()
    var check by remember(instance?.id) { mutableStateOf<DesktopCheck?>(null) }
    var checking by remember(instance?.id) { mutableStateOf(false) }
    var checkError by remember(instance?.id) { mutableStateOf<String?>(null) }

    fun runCheck() {
        val target = instance ?: return
        checking = true
        checkError = null
        scope.launch {
            try {
                check = manager.check(target.id)
                if (check == null) checkError = "Prüfung lieferte kein Ergebnis"
                if (launchRequest == target.id) {
                    onLaunchHandled()
                    if (check?.installed(settings.session) == true && (state == DesktopState.Stopped || state is DesktopState.Failed)) onStart(target)
                }
            } catch (e: Exception) {
                checkError = e.message ?: e.javaClass.simpleName
                if (launchRequest == target.id) onLaunchHandled()
            } finally {
                checking = false
            }
        }
    }
    LaunchedEffect(instance?.id) { if (instance != null) runCheck() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Desktop", style = MaterialTheme.typography.headlineSmall)
        Text(
            when (settings.session) {
                DesktopSessionType.PLASMA ->
                    "KDE Plasma 6: KWin (Wayland, mit Xwayland), Plasma-Shell mit Taskleiste, Startmenü, KRunner, " +
                        "Systemeinstellungen, Dolphin, Konsole und Kate. KWin rendert per Software (llvmpipe); OpenGL der Anwendungen je nach Grafikmodus."
                DesktopSessionType.OPENBOX ->
                    "Einfache X11-Sitzung mit TigerVNC, Openbox und tint2 – kein KDE Plasma. KDE-Anwendungen laufen als " +
                        "einzelne Programme. OpenGL der Anwendungen je nach Grafikmodus."
            } + " Das Bild ist nur über einen privaten Unix-Socket der App erreichbar.",
            style = MaterialTheme.typography.bodyMedium,
        )
        if (instances.isEmpty()) {
            Text("Keine einsatzbereite Linux-Instanz. Bitte zuerst Arch Linux ARM installieren.")
            return@Column
        }
        if (instances.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                instances.forEach { i ->
                    FilterChip(selected = i.id == instance?.id, onClick = { selected = i.id }, label = { Text(i.name) })
                }
            }
        }
        val target = instance ?: return@Column

        AetherCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Installation", style = MaterialTheme.typography.titleMedium)
                val c = check
                when {
                    checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.padding(2.dp))
                        Text("Prüfe Pakete …")
                    }
                    checkError != null -> Text("Prüfung fehlgeschlagen: $checkError", color = MaterialTheme.colorScheme.error)
                    c == null -> Unit
                    c.installed(settings.session) -> Text("Pakete für ${settings.session.title} installiert")
                    else -> Text("${settings.session.title} – es fehlen: ${c.missingFor(settings.session).joinToString(", ")}")
                }
                if (c != null) {
                    Text(
                        if (c.hardwareAcceleration) "Render-Node gefunden (${c.renderNode}) – Hardwarebeschleunigung ist trotzdem nicht freigegeben (siehe Dokumentation)."
                        else "Kein /dev/dri (unter Android ohne Root normal) – GPU nur über VirGL, siehe Grafik-Selbsttest.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (settings.audio && !c.audioInstalled) Text("Audio: es fehlen ${c.audioMissing.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onInstall(target.id, manager.installScript(settings.audio)) }) {
                        Text(if (c?.installed(settings.session) == true) "Pakete aktualisieren" else "Desktop installieren")
                    }
                    TextButton(onClick = ::runCheck, enabled = !checking) { Text("Erneut prüfen") }
                }
            }
        }

        SettingsCard(settingsStore)

        GraphicsSelfTestCard(
            enabled = state == DesktopState.Stopped || state is DesktopState.Failed,
            store = settingsStore,
            run = { manager.graphicsSelfTest(target.id, defaultUser(target)) },
        )

        AetherCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sitzung", style = MaterialTheme.typography.titleMedium)
                when (state) {
                    DesktopState.Stopped -> Text("Beendet – keine Desktop-Prozesse aktiv.")
                    DesktopState.Starting -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator()
                        Text("Desktop startet …")
                    }
                    DesktopState.Stopping -> Text("Wird beendet …")
                    is DesktopState.Failed -> Text("Fehlgeschlagen: ${state.reason}", color = MaterialTheme.colorScheme.error)
                    is DesktopState.Running -> Text("Läuft")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onStart(target) },
                        enabled = check?.installed(settings.session) == true && (state == DesktopState.Stopped || state is DesktopState.Failed),
                    ) { Text("${settings.session.title} starten") }
                    if (state == DesktopState.Starting) OutlinedButton(onClick = manager::stop) { Text("Abbrechen") }
                }
                if (log.isNotEmpty() && state !is DesktopState.Running) {
                    Text(
                        log.takeLast(25).joinToString("\n"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

/**
 * Grafik-Selbsttest (ADR-044): Geräteanalyse, VirGL-Server, Prüfbild im Gast mit VirGL und llvmpipe.
 * Das Ergebnis steuert den Modus „Automatisch“.
 */
@Composable
private fun GraphicsSelfTestCard(enabled: Boolean, store: DesktopSettingsStore, run: suspend () -> DesktopManager.GraphicsSelfTest) {
    val scope = rememberCoroutineScope()
    val settings by store.settings.collectAsStateWithLifecycle()
    var running by remember { mutableStateOf(false) }
    AetherCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Grafik-Selbsttest", style = MaterialTheme.typography.titleMedium)
            Text(
                "Prüft den GPU-Treiber von Android und rendert im Linux-Gast ein Prüfbild über VirGL und über llvmpipe. " +
                    "Dauert einige Minuten (beim ersten Mal wird das Testprogramm gebaut).",
                style = MaterialTheme.typography.bodySmall,
            )
            if (running) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.padding(2.dp))
                    Text("Selbsttest läuft …")
                }
            }
            settings.gpuSelfTest?.let {
                Text(it, fontFamily = FontFamily.Monospace, fontSize = 11.sp, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(
                enabled = enabled && !running,
                onClick = {
                    running = true
                    scope.launch {
                        val summary = try {
                            val r = run()
                            store.update { it.copy(gpuValidated = r.gl?.hardwareFaster == true, gpuSelfTest = r.lines.joinToString("\n")) }
                            null
                        } catch (e: Exception) {
                            "Selbsttest fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}"
                        } finally {
                            running = false
                        }
                        if (summary != null) store.update { it.copy(gpuValidated = false, gpuSelfTest = summary) }
                    }
                },
            ) { Text("Selbsttest starten") }
            if (!enabled) Text("Nur bei beendeter Desktop-Sitzung möglich.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SettingsCard(store: DesktopSettingsStore) {
    AetherCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Einstellungen", style = MaterialTheme.typography.titleMedium)
            DesktopSettingsContent(store)
        }
    }
}

/** Desktop-Einstellungen (Skalierung, Auflösung, Eingabe, Audio, Belegung) – auch im Bereich „Einstellungen“. */
@Composable
fun DesktopSettingsContent(store: DesktopSettingsStore, modifier: Modifier = Modifier) {
    val settings by store.settings.collectAsStateWithLifecycle()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Sitzung", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopSessionType.entries.forEach { t ->
                FilterChip(selected = settings.session == t, onClick = { store.update { it.copy(session = t) } }, label = { Text(t.title) })
            }
        }
        Text("Grafik (OpenGL der Linux-Anwendungen)", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GraphicsMode.entries.forEach { g ->
                FilterChip(selected = settings.graphics == g, onClick = { store.update { it.copy(graphics = g) } }, label = { Text(g.title) })
            }
        }
        Text(
            when (settings.graphics) {
                GraphicsMode.AUTO ->
                    if (settings.gpuValidated) "Automatisch: VirGL (Selbsttest bestanden und schneller als llvmpipe)."
                    else "Automatisch: Software-Rendering, bis der Grafik-Selbsttest VirGL auf der GPU nachweist (Bereich Desktop)."
                GraphicsMode.HARDWARE -> "VirGL: Anwendungen rendern über den VirGL-Server der App mit dem GPU-Treiber von Android. " +
                    "Startet der Server nicht, wird automatisch llvmpipe verwendet."
                GraphicsMode.SOFTWARE -> "llvmpipe: Rendering auf der CPU (Rückfall bei Grafikfehlern)."
            } + " Experimentelle Backends (Venus/Zink): nicht verfügbar – Android bietet die nötigen Schnittstellen ohne Root nicht.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text("Skalierung (DPI)", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopSettings.SCALE_CHOICES.forEach { s ->
                FilterChip(
                    selected = settings.scale == s,
                    onClick = { store.update { it.copy(scale = s) } },
                    label = { Text(s?.let { "${(it * 100).toInt()} %" } ?: "Automatisch") },
                )
            }
        }
        Text("Auflösung", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ResolutionLimit.entries.forEach { r ->
                FilterChip(selected = settings.resolution == r, onClick = { store.update { it.copy(resolution = r) } }, label = { Text(r.title) })
            }
        }
        Text("Bildrate (höchstens)", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopSettings.FRAME_RATE_CHOICES.forEach { fps ->
                FilterChip(selected = settings.frameRate == fps, onClick = { store.update { it.copy(frameRate = fps) } }, label = { Text("$fps fps") })
            }
        }
        SwitchRow("Animationen in KDE-Anwendungen", settings.animations) { v -> store.update { it.copy(animations = v) } }
        SwitchRow("Auflösung folgt dem Fenster", settings.dynamicResolution) { v -> store.update { it.copy(dynamicResolution = v) } }
        SwitchRow("Touch als Trackpad (relativer Zeiger)", settings.touchMode == TouchMode.TRACKPAD) { v ->
            store.update { it.copy(touchMode = if (v) TouchMode.TRACKPAD else TouchMode.DIRECT) }
        }
        SwitchRow("Audio-Brücke (PulseAudio, experimentell)", settings.audio) { v -> store.update { it.copy(audio = v) } }
        Text("Tastaturbelegung im Linux-Desktop", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("de" to "Deutsch (QWERTZ)", "us" to "US (QWERTY)").forEach { (k, title) ->
                FilterChip(selected = settings.keymap == k, onClick = { store.update { it.copy(keymap = k) } }, label = { Text(title) })
            }
        }
        Text(
            "Grafik, Skalierung, Bildrate, Animationen, Belegung und Audio gelten ab dem nächsten Start der Sitzung.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Blendet Status- und Navigationsleiste im Vollbild aus (Wischen vom Rand zeigt sie kurz). */
@Composable
private fun SystemBars(hidden: Boolean) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(hidden) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (hidden) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
