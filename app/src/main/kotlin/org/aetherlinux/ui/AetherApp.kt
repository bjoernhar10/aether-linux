package org.aetherlinux.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.aetherlinux.BuildConfig
import org.aetherlinux.R
import org.aetherlinux.di.AppContainer
import org.aetherlinux.ui.about.AboutScreen
import org.aetherlinux.ui.compat.CompatibilityScreen
import org.aetherlinux.ui.compat.CompatibilityViewModel
import org.aetherlinux.ui.home.HomeScreen
import org.aetherlinux.ui.home.HomeViewModel
import org.aetherlinux.ui.instance.InstanceScreen
import org.aetherlinux.ui.instance.InstanceViewModel
import org.aetherlinux.ui.terminal.TerminalScreen
import org.aetherlinux.ui.desktop.DesktopScreen
import org.aetherlinux.ui.desktop.DesktopIcon
import org.aetherlinux.ui.runtime.RuntimePrototypeScreen
import org.aetherlinux.ui.runtime.RuntimePrototypeViewModel

enum class Destination(@StringRes val label: Int, val icon: ImageVector) {
    HOME(R.string.nav_home, Icons.Filled.Home),
    COMPAT(R.string.nav_compat, Icons.Filled.CheckCircle),
    TERMINAL(R.string.nav_terminal, Icons.Filled.PlayArrow),
    DESKTOP(R.string.nav_desktop, DesktopIcon),
    RUNTIME(R.string.nav_runtime, Icons.Filled.Build),
    ABOUT(R.string.nav_about, Icons.Filled.Info),
}

/**
 * App-Gerüst. Auf breiten Fenstern (Tablet, ≥ 600 dp) eine NavigationRail,
 * sonst eine NavigationBar – Android 16 erzwingt frei skalierbare Fenster.
 */
@Composable
fun AetherApp(container: AppContainer) {
    var current by rememberSaveable { mutableStateOf(Destination.HOME) }
    // Benachrichtigung des Foreground Service (Installation/Sitzungen) – ohne
    // Erlaubnis läuft der Dienst trotzdem, nur unsichtbar in der Leiste.
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    var openInstance by rememberSaveable { mutableStateOf<String?>(null) }
    var desktopFullscreen by rememberSaveable { mutableStateOf(false) }
    /** Instanz, für die der Desktop-Tab KDE Plasma automatisch starten soll. */
    var desktopLaunch by rememberSaveable { mutableStateOf<String?>(null) }
    val homeViewModel: HomeViewModel = viewModel {
        HomeViewModel(
            container.instanceRepository,
            container.linuxRuntime,
            container.processSupervisor,
            install = { name, user -> container.linuxManager.createAndInstall(name, user) },
            manager = container.instanceManager,
        )
    }
    val compatViewModel: CompatibilityViewModel = viewModel { CompatibilityViewModel(container.compatibilityChecker) }
    val runtimeViewModel: RuntimePrototypeViewModel = viewModel { RuntimePrototypeViewModel(container.probeExecutor) }

    val content: @Composable (Modifier) -> Unit = { modifier ->
        when (current) {
            Destination.HOME -> when (val id = openInstance) {
                null -> HomeScreen(homeViewModel, onOpenInstance = { openInstance = it }, modifier = modifier)
                else -> {
                    val instanceViewModel: InstanceViewModel = viewModel(key = "instance-$id") {
                        InstanceViewModel(
                            id, container.instanceRepository, container.linuxManager, container.sessionManager,
                            container.instanceManager, container.desktopManager,
                        )
                    }
                    InstanceScreen(
                        instanceViewModel,
                        onOpenTerminal = { sessionId ->
                            container.terminalWorkspace.update { it.select(sessionId) }
                            current = Destination.TERMINAL
                        },
                        onStartDesktop = { instanceId ->
                            desktopLaunch = instanceId
                            current = Destination.DESKTOP
                        },
                        onBack = { openInstance = null },
                        modifier = modifier,
                    )
                }
            }
            Destination.TERMINAL -> TerminalScreen(container.sessionManager, container.terminalWorkspace, container.terminalSettings, modifier)
            Destination.DESKTOP -> DesktopScreen(
                manager = container.desktopManager,
                settingsStore = container.desktopSettings,
                instances = container.instanceRepository,
                linux = container.linuxManager,
                onInstall = { instanceId, script ->
                    val session = container.sessionManager.open(instanceId, org.aetherlinux.runtime.api.GuestUser.ROOT, "Desktop-Installation", script)
                    container.terminalWorkspace.update { it.select(session.id) }
                    current = Destination.TERMINAL
                },
                fullscreen = desktopFullscreen,
                onFullscreenChange = { desktopFullscreen = it },
                launchRequest = desktopLaunch,
                onLaunchHandled = { desktopLaunch = null },
                modifier = modifier,
            )
            Destination.COMPAT -> CompatibilityScreen(compatViewModel, modifier)
            Destination.RUNTIME -> RuntimePrototypeScreen(runtimeViewModel, modifier)
            Destination.ABOUT -> AboutScreen(BuildConfig.VERSION_NAME, modifier)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (current == Destination.DESKTOP && desktopFullscreen) {
            // Vollbild: ohne Navigation und Systemleisten, der Desktop füllt das Fenster.
            content(Modifier.fillMaxSize())
        } else if (maxWidth >= 600.dp) {
            Scaffold { padding ->
                Row(Modifier.padding(padding)) {
                    NavigationRail {
                        Destination.entries.forEach { d ->
                            NavigationRailItem(
                                selected = d == current,
                                onClick = { current = d },
                                icon = { Icon(d.icon, contentDescription = null) },
                                label = { Text(stringResource(d.label)) },
                            )
                        }
                    }
                    content(Modifier.fillMaxSize())
                }
            }
        } else {
            Scaffold(
                bottomBar = {
                    NavigationBar {
                        Destination.entries.forEach { d ->
                            NavigationBarItem(
                                selected = d == current,
                                onClick = { current = d },
                                icon = { Icon(d.icon, contentDescription = null) },
                                label = { Text(stringResource(d.label)) },
                            )
                        }
                    }
                },
            ) { padding -> content(Modifier.padding(padding).fillMaxSize()) }
        }
    }
}
