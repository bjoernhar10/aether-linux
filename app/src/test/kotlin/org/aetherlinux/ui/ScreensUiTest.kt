package org.aetherlinux.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.aetherlinux.ui.dashboard.DashboardActions
import org.aetherlinux.ui.dashboard.DashboardContent
import org.aetherlinux.ui.dashboard.DashboardEmptyPreview
import org.aetherlinux.ui.dashboard.PreviewDashboardState
import org.aetherlinux.ui.files.FilesActions
import org.aetherlinux.ui.files.FilesContent
import org.aetherlinux.ui.files.PreviewFilesState
import org.aetherlinux.ui.settings.InputHelpPreview
import org.aetherlinux.ui.settings.SettingsListPreview
import org.aetherlinux.ui.theme.AetherPreview
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Bildschirme mit festen Zuständen in verschiedenen Fenstergrößen. Die
 * Zustände sind ausschließlich Testeingaben – die App selbst zeigt nur echte
 * Werte aus den ViewModels.
 */
@RunWith(RobolectricTestRunner::class)
class ScreensUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(qualifiers = "de-rDE-w1100dp-h1000dp-land-xhdpi")
    fun dashboardWide() {
        var opened = false
        compose.setContent { AetherPreview { DashboardContent(PreviewDashboardState, DashboardActions(onOpenFiles = { opened = true })) } }
        compose.onNodeWithText("Dateien").performScrollTo().performClick()
        assertTrue(opened)
        Screenshots.capture(compose, "dashboard-wide")
    }

    @Test
    @Config(qualifiers = "de-rDE-w400dp-h1800dp-port-xhdpi")
    fun dashboardCompact() {
        compose.setContent { AetherPreview { DashboardContent(PreviewDashboardState, DashboardActions()) } }
        compose.onNodeWithText("Dateien").performScrollTo().assertIsDisplayed()
        Screenshots.capture(compose, "dashboard-compact")
    }

    @Test
    @Config(qualifiers = "de-rDE-w700dp-h900dp-xhdpi")
    fun dashboardEmpty() {
        compose.setContent { DashboardEmptyPreview() }
        Screenshots.capture(compose, "dashboard-empty")
    }

    @Test
    @Config(qualifiers = "de-rDE-w1100dp-h760dp-land-xhdpi")
    fun filesWide() {
        compose.setContent { AetherPreview { FilesContent(PreviewFilesState, FilesActions()) } }
        // Liste und Detailbereich nebeneinander
        compose.onAllNodesWithText("notizen.md").assertCountEquals(2)
        Screenshots.capture(compose, "files-wide")
    }

    @Test
    @Config(qualifiers = "de-rDE-w400dp-h820dp-port-xhdpi")
    fun filesCompact() {
        compose.setContent { AetherPreview { FilesContent(PreviewFilesState.copy(selected = null), FilesActions()) } }
        compose.onNodeWithText("notizen.md").assertIsDisplayed()
        Screenshots.capture(compose, "files-compact")
    }

    @Test
    @Config(qualifiers = "de-rDE-w400dp-h800dp-xhdpi")
    fun settingsList() {
        compose.setContent { SettingsListPreview() }
        compose.onNodeWithText("Tastatur und Bedienung").assertIsDisplayed()
        Screenshots.capture(compose, "settings-list")
    }

    @Test
    @Config(qualifiers = "de-rDE-w800dp-h1100dp-xhdpi")
    fun inputHelp() {
        compose.setContent { InputHelpPreview() }
        compose.onNodeWithText("Strg+Alt+5").assertIsDisplayed()
        Screenshots.capture(compose, "settings-input")
    }
}
