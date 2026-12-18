package org.aetherlinux.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import org.aetherlinux.BuildConfig
import org.aetherlinux.di.AppContainer
import org.aetherlinux.instance.InstanceState
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.ui.compat.CompatibilityScreen
import org.aetherlinux.ui.compat.CompatibilityViewModel
import org.aetherlinux.ui.dashboard.DashboardActions
import org.aetherlinux.ui.dashboard.DashboardScreen
import org.aetherlinux.ui.dashboard.DashboardViewModel
import org.aetherlinux.ui.dashboard.statusText
import org.aetherlinux.ui.dashboard.tone
import org.aetherlinux.ui.desktop.DesktopScreen
import org.aetherlinux.ui.desktop.DesktopSettingsContent
import org.aetherlinux.ui.files.ContentResolverDocuments
import org.aetherlinux.ui.files.FilesScreen
import org.aetherlinux.ui.files.FilesViewModel
import org.aetherlinux.ui.home.HomeViewModel
import org.aetherlinux.ui.home.InstancesScreen
import org.aetherlinux.ui.instance.InstanceScreen
import org.aetherlinux.ui.instance.InstanceViewModel
import org.aetherlinux.ui.navigation.BottomNavigation
import org.aetherlinux.ui.navigation.Destination
import org.aetherlinux.ui.navigation.NavLayout
import org.aetherlinux.ui.navigation.NavigationShortcuts
import org.aetherlinux.ui.navigation.RailNavigation
import org.aetherlinux.ui.navigation.SideNavigation
import org.aetherlinux.ui.navigation.SidebarStatus
import org.aetherlinux.ui.navigation.navLayoutFor
import org.aetherlinux.ui.components.Tone
import org.aetherlinux.ui.diagnostics.DiagnosticsContent
import org.aetherlinux.ui.diagnostics.DiagnosticsViewModel
import org.aetherlinux.ui.runtime.RuntimePrototypeScreen
import org.aetherlinux.ui.runtime.RuntimePrototypeViewModel
import org.aetherlinux.ui.settings.AboutContent
import org.aetherlinux.ui.setup.SetupWizardScreen
import org.aetherlinux.ui.setup.SetupWizardViewModel
import org.aetherlinux.ui.settings.InputHelpContent
import org.aetherlinux.ui.settings.PerformanceSettingsContent
import org.aetherlinux.ui.settings.SettingsPage
import org.aetherlinux.ui.settings.SettingsScreen
import org.aetherlinux.ui.settings.SettingsSection
import org.aetherlinux.ui.terminal.TerminalScreen
import org.aetherlinux.ui.terminal.TerminalSettingsContent

/**
 * App-Gerüst mit sechs Bereichen. Die Navigation passt sich der tatsächlichen
 * Fenstergröße an (Seitenleiste, Leiste mit Symbolen oder untere Leiste,
 * ADR-036) – auch im Split-Screen und in freien Fenstern. Strg+Alt+1…6
 * wechselt den Bereich von der Hardware-Tastatur aus.
 */
@Composable
fun AetherApp(container: AppContainer) {
    var current by rememberSaveable { mutableStateOf(Destination.DASHBOARD) }
    val context = LocalContext.current
    // Benachrichtigung des Foreground Service (Installation/Sitzungen) – ohne
    // Erlaubnis läuft der Dienst trotzdem, nur unsichtbar in der Leiste.
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    DisposableEffect(Unit) {
        NavigationShortcuts.handler = { current = it }
        onDispose { NavigationShortcuts.handler = null }
    }

    var openInstance by rememberSaveable { mutableStateOf<String?>(null) }
    /** Einrichtungsassistent: `null` = geschlossen, "" = neue Installation, sonst Instanz-ID. */
    var wizard by rememberSaveable { mutableStateOf<String?>(null) }
    var wizardSession by rememberSaveable { mutableIntStateOf(0) }
    fun openWizard(instanceId: String?) {
        wizardSession++
        wizard = instanceId.orEmpty()
    }
    var desktopFullscreen by rememberSaveable { mutableStateOf(false) }
    /** Instanz, für die der Desktop-Bereich KDE Plasma automatisch starten soll. */
    var desktopLaunch by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val dashboard: DashboardViewModel = viewModel {
        DashboardViewModel(
            container.instanceRepository, container.instanceManager, container.linuxManager, container.sessionManager,
            container.desktopManager, container.linuxRuntime, container.processSupervisor, container.hostStats, container.uiPreferences,
        )
    }
    val instances: HomeViewModel = viewModel {
        HomeViewModel(
            container.instanceRepository,
            container.linuxRuntime,
            container.processSupervisor,
            manager = container.instanceManager,
        )
    }
    val files: FilesViewModel = viewModel {
        FilesViewModel(
            container.instanceRepository, container.linuxManager, container.sessionManager, container.uiPreferences,
            ContentResolverDocuments(context.applicationContext.contentResolver),
        )
    }
    val compat: CompatibilityViewModel = viewModel { CompatibilityViewModel(container.compatibilityChecker) }
    val runtime: RuntimePrototypeViewModel = viewModel { RuntimePrototypeViewModel(container.probeExecutor) }
    val diagnostics: DiagnosticsViewModel = viewModel { DiagnosticsViewModel({ container.diagnostics.collect() }, container.crashLog) }
    val dashboardState by dashboard.state.collectAsStateWithLifecycle()

    fun showTerminal(sessionId: Int) {
        container.terminalWorkspace.update { it.select(sessionId) }
        current = Destination.TERMINAL
    }

    fun openTerminal(instanceId: String, asRoot: Boolean) {
        dashboard.openTerminal(instanceId, asRoot)
            .onSuccess(::showTerminal)
            .onFailure { e -> scope.launch { snackbar.showSnackbar("Terminal konnte nicht starten: ${e.message ?: e.javaClass.simpleName}") } }
    }

    val active = dashboardState.active
    val activeReady = active?.takeIf { it.state == InstanceState.READY && !it.busy }
    val dashboardActions = DashboardActions(
        onSelectInstance = dashboard::selectInstance,
        onStartInstance = dashboard::startInstance,
        onStopInstance = dashboard::stopInstance,
        onOpenTerminal = { asRoot -> activeReady?.let { openTerminal(it.id, asRoot) } },
        onOpenSession = ::showTerminal,
        onShowTerminals = { current = Destination.TERMINAL },
        onOpenDesktop = { current = Destination.DESKTOP },
        onStartDesktop = {
            desktopLaunch = activeReady?.id
            current = Destination.DESKTOP
        },
        onStopDesktop = dashboard::stopDesktop,
        onOpenFiles = { current = Destination.FILES },
        onOpenInstance = { id ->
            openInstance = id
            current = Destination.INSTANCES
        },
        onCreateInstance = { openWizard(null) },
        onResumeSetup = { id -> openWizard(id) },
    )

    // Erster Start: Instanzen laden, unterbrochene Installationen erkennen und –
    // solange es keine Instanz gibt – den Einrichtungsassistenten einmalig öffnen.
    LaunchedEffect(Unit) {
        runCatching { container.instanceRepository.load() }
        container.linuxManager.recoverInterrupted()
        if (!container.uiPreferences.setupWizardShown && container.instanceRepository.instances.value.isEmpty()) {
            container.uiPreferences.markSetupWizardShown()
            openWizard(null)
        }
    }

    @Composable
    fun InstanceDetail(id: String, onBack: (() -> Unit)?, modifier: Modifier) {
        val vm: InstanceViewModel = viewModel(key = "instance-$id") {
            InstanceViewModel(
                id, container.instanceRepository, container.linuxManager, container.sessionManager,
                container.instanceManager, container.desktopManager,
            )
        }
        InstanceScreen(
            vm,
            onOpenTerminal = ::showTerminal,
            onStartDesktop = { instanceId ->
                desktopLaunch = instanceId
                current = Destination.DESKTOP
            },
            onBack = onBack,
            modifier = modifier,
            onDeleted = { openInstance = null },
            onOpenSetup = { openWizard(id) },
        )
    }

    val content: @Composable (Modifier) -> Unit = { modifier ->
        when (current) {
            Destination.DASHBOARD -> DashboardScreen(dashboard, dashboardActions, modifier)
            Destination.TERMINAL -> TerminalScreen(
                container.sessionManager, container.terminalWorkspace, container.terminalSettings, modifier,
                onOpenTerminal = activeReady?.let { a -> { openTerminal(a.id, asRoot = false) } },
            )
            Destination.DESKTOP -> DesktopScreen(
                manager = container.desktopManager,
                apps = container.appManager,
                settingsStore = container.desktopSettings,
                instances = container.instanceRepository,
                linux = container.linuxManager,
                onInstall = { instanceId, script ->
                    runCatching { container.sessionManager.open(instanceId, GuestUser.ROOT, "Desktop-Installation", script) }
                        .onSuccess { showTerminal(it.id) }
                        .onFailure { e -> scope.launch { snackbar.showSnackbar("Installation konnte nicht starten: ${e.message}") } }
                },
                fullscreen = desktopFullscreen,
                onFullscreenChange = { desktopFullscreen = it },
                launchRequest = desktopLaunch,
                onLaunchHandled = { desktopLaunch = null },
                modifier = modifier,
            )
            Destination.INSTANCES -> BoxWithConstraints(modifier) {
                val selected = openInstance
                if (maxWidth >= 960.dp) {
                    // Liste und Details nebeneinander.
                    Row(Modifier.fillMaxSize()) {
                        InstancesScreen(
                            instances,
                            onOpenInstance = { openInstance = it },
                            modifier = Modifier.width(400.dp).fillMaxHeight(),
                            selectedId = selected,
                            onCreateInstance = dashboardActions.onCreateInstance,
                        )
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        val detail = selected ?: dashboardState.instances.firstOrNull()?.id
                        if (detail != null) {
                            InstanceDetail(detail, onBack = null, Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                } else if (selected == null) {
                    InstancesScreen(
                        instances,
                        onOpenInstance = { openInstance = it },
                        modifier = Modifier.fillMaxSize(),
                        onCreateInstance = dashboardActions.onCreateInstance,
                    )
                } else {
                    BackHandler { openInstance = null }
                    InstanceDetail(selected, onBack = { openInstance = null }, Modifier.fillMaxSize())
                }
            }
            Destination.FILES -> FilesScreen(
                files,
                onOpenTerminal = ::showTerminal,
                onCreateInstance = dashboardActions.onCreateInstance,
                modifier = modifier,
            )
            Destination.SETTINGS -> SettingsScreen(modifier) { section, m ->
                when (section) {
                    SettingsSection.TERMINAL -> SettingsPage(m) { TerminalSettingsContent(container.terminalSettings) }
                    SettingsSection.DESKTOP -> SettingsPage(m) { DesktopSettingsContent(container.desktopSettings) }
                    SettingsSection.PERFORMANCE -> SettingsPage(m) {
                        PerformanceSettingsContent(container.desktopSettings, container.terminalSettings)
                    }
                    SettingsSection.INPUT -> InputHelpContent(m)
                    SettingsSection.COMPATIBILITY -> CompatibilityScreen(compat, m)
                    SettingsSection.RUNTIME -> RuntimePrototypeScreen(runtime, m)
                    SettingsSection.DIAGNOSTICS -> SettingsPage(m) { DiagnosticsContent(diagnostics) }
                    SettingsSection.ABOUT -> AboutContent(BuildConfig.VERSION_NAME, m)
                }
            }
        }
    }

    val onSelect: (Destination) -> Unit = { d ->
        // Erneutes Wählen von „Linux-Instanzen“ führt zur Liste zurück.
        if (d == current && d == Destination.INSTANCES) openInstance = null
        current = d
    }

    wizard?.let { target ->
        val setupVm: SetupWizardViewModel = viewModel(key = "setup-$wizardSession-$target") {
            SetupWizardViewModel(
                container.linuxManager, container.compatibilityChecker, container.linuxRuntime,
                container.paths.filesDir,
                freeSpace = { dir -> org.aetherlinux.linux.allocatableBytes(context, dir) },
                resumeInstanceId = target.ifEmpty { null },
            )
        }
        BackHandler { wizard = null }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            SetupWizardScreen(
                setupVm,
                onClose = { wizard = null },
                onFinished = { id ->
                    wizard = null
                    dashboard.selectInstance(id)
                    openInstance = null
                    current = Destination.DASHBOARD
                },
            )
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (current == Destination.DESKTOP && desktopFullscreen) {
            // Vollbild: ohne Navigation und Systemleisten, der Desktop füllt das Fenster.
            content(Modifier.fillMaxSize())
            return@BoxWithConstraints
        }
        val layout = navLayoutFor(maxWidth, maxHeight)
        val insets = WindowInsets.safeDrawing
        when (layout) {
            NavLayout.SIDEBAR, NavLayout.RAIL -> Row(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
                if (layout == NavLayout.SIDEBAR) {
                    SideNavigation(current, onSelect, footer = {
                        if (active != null) {
                            SidebarStatus(
                                title = active.name,
                                detail = active.statusText(),
                                tone = active.tone(),
                                onClick = { dashboardActions.onOpenInstance(active.id) },
                            )
                        } else if (dashboardState.loaded) {
                            SidebarStatus("Keine Instanz", "Neue Instanz anlegen", Tone.IDLE, dashboardActions.onCreateInstance)
                        }
                    })
                } else {
                    RailNavigation(current, onSelect)
                }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(1f).fillMaxHeight().imePadding()) {
                    content(Modifier.fillMaxSize())
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
                }
            }
            NavLayout.BOTTOM_BAR -> Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .weight(1f)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .imePadding(),
                ) {
                    content(Modifier.fillMaxSize())
                    SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(16.dp))
                }
                BottomNavigation(current, onSelect)
            }
        }
    }
}
