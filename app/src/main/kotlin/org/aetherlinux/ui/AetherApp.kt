package org.aetherlinux.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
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
import org.aetherlinux.ui.runtime.RuntimePrototypeScreen
import org.aetherlinux.ui.runtime.RuntimePrototypeViewModel

enum class Destination(@StringRes val label: Int, val icon: ImageVector) {
    HOME(R.string.nav_home, Icons.Filled.Home),
    COMPAT(R.string.nav_compat, Icons.Filled.CheckCircle),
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
    val homeViewModel: HomeViewModel = viewModel { HomeViewModel(container.instanceRepository, container.linuxRuntime, container.processSupervisor) }
    val compatViewModel: CompatibilityViewModel = viewModel { CompatibilityViewModel(container.compatibilityChecker) }
    val runtimeViewModel: RuntimePrototypeViewModel = viewModel { RuntimePrototypeViewModel(container.probeExecutor) }

    val content: @Composable (Modifier) -> Unit = { modifier ->
        when (current) {
            Destination.HOME -> HomeScreen(homeViewModel, modifier)
            Destination.COMPAT -> CompatibilityScreen(compatViewModel, modifier)
            Destination.RUNTIME -> RuntimePrototypeScreen(runtimeViewModel, modifier)
            Destination.ABOUT -> AboutScreen(BuildConfig.VERSION_NAME, modifier)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 600.dp) {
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
