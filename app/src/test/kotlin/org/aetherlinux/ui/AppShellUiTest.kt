package org.aetherlinux.ui

import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.robolectric.RuntimeEnvironment
import org.aetherlinux.di.DefaultAppContainer
import org.aetherlinux.ui.navigation.Destination
import org.aetherlinux.ui.navigation.NavigationShortcuts
import org.aetherlinux.ui.theme.AetherTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Das vollständige App-Gerüst mit dem echten [DefaultAppContainer] (leerer
 * App-Speicher, also ohne installierte Instanz) in typischen Fenstergrößen:
 * Tablet quer und hoch, Split-Screen, Telefon hoch und quer.
 */
@RunWith(RobolectricTestRunner::class)
class AppShellUiTest {
    @get:Rule val compose = createComposeRule()

    /** [firstRun]: Einrichtungsassistent beim Start zulassen (sonst als bereits gezeigt markiert). */
    private fun launch(firstRun: Boolean = false) {
        val app = RuntimeEnvironment.getApplication()
        // Robolectric setzt kein nativeLibraryDir; ohne PRoot-Binärdatei meldet die Runtime „nicht verfügbar“.
        app.applicationInfo.nativeLibraryDir = java.io.File(app.filesDir.parentFile, "lib").apply { mkdirs() }.path
        app.getSharedPreferences(SharedUiPreferences.FILE, android.content.Context.MODE_PRIVATE).edit()
            .putBoolean(SharedUiPreferences.KEY_WIZARD, !firstRun).commit()
        val container = DefaultAppContainer(app)
        compose.setContent { AetherTheme { AetherApp(container) } }
        compose.waitForIdle()
    }

    /** Strg + linke Alt + Ziffer, wie von einer Hardware-Tastatur. */
    private fun shortcut(destination: Destination) {
        val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        val code = KeyEvent.KEYCODE_1 + destination.ordinal
        compose.runOnUiThread {
            assertTrue(NavigationShortcuts.dispatch(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, code, 0, meta)))
            assertTrue(NavigationShortcuts.dispatch(KeyEvent(0, 0, KeyEvent.ACTION_UP, code, 0, meta)))
        }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "de-rDE-w1280dp-h800dp-land-xhdpi")
    fun tabletLandscapeUsesSidebarAndShortcuts() {
        launch()
        // Seitenleiste mit allen Bereichen und Fußbereich ohne Instanz
        compose.onNodeWithText("Linux-Instanzen").assertIsDisplayed()
        compose.onNodeWithText("Einstellungen").assertIsDisplayed()
        compose.onNodeWithText("Keine Instanz").assertIsDisplayed()
        Screenshots.capture(compose, "app-tablet-dashboard")

        shortcut(Destination.TERMINAL)
        compose.onNodeWithText("Keine Terminal-Sitzung").assertIsDisplayed()
        Screenshots.capture(compose, "app-tablet-terminal")

        shortcut(Destination.DESKTOP)
        Screenshots.capture(compose, "app-tablet-desktop")

        shortcut(Destination.INSTANCES)
        compose.onNodeWithText("Neue Instanz").assertIsDisplayed()
        Screenshots.capture(compose, "app-tablet-instances")

        shortcut(Destination.FILES)
        compose.onNodeWithText("Keine Linux-Instanz").assertIsDisplayed()
        Screenshots.capture(compose, "app-tablet-files")

        shortcut(Destination.SETTINGS)
        // Liste und Terminal-Einstellungen nebeneinander
        compose.onNodeWithText("Tastatur und Bedienung").assertIsDisplayed()
        Screenshots.capture(compose, "app-tablet-settings")
        compose.onNodeWithText("Über Aether Linux").performClick()
        compose.onAllNodesWithText("GPL-3.0-or-later")[0].assertIsDisplayed()
        Screenshots.capture(compose, "app-tablet-about")
    }

    @Test
    @Config(qualifiers = "de-rDE-w800dp-h1280dp-port-xhdpi")
    fun tabletPortraitUsesRail() {
        launch()
        compose.onNodeWithContentDescription("Dateien", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Keine Linux-Instanz").assertIsDisplayed()
        Screenshots.capture(compose, "app-portrait-files")
    }

    @Test
    @Config(qualifiers = "de-rDE-w640dp-h800dp-xhdpi")
    fun splitScreen() {
        launch()
        Screenshots.capture(compose, "app-split-dashboard")
        compose.onNodeWithContentDescription("Einstellungen", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Runtime-Diagnose").assertIsDisplayed()
        Screenshots.capture(compose, "app-split-settings")
    }

    @Test
    @Config(qualifiers = "de-rDE-w400dp-h800dp-port-xhdpi")
    fun phonePortraitUsesBottomBar() {
        launch()
        Screenshots.capture(compose, "app-phone-dashboard")
        compose.onNodeWithContentDescription("Linux-Instanzen", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Neue Instanz").assertIsDisplayed()
        Screenshots.capture(compose, "app-phone-instances")
        // Einstellungen: erst Liste, dann Unterseite mit Zurück
        compose.onNodeWithContentDescription("Einstellungen", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Tastatur und Bedienung").performClick()
        compose.onNodeWithText("Strg+Alt+1").assertIsDisplayed()
        Screenshots.capture(compose, "app-phone-input")
    }

    @Test
    @Config(qualifiers = "de-rDE-w800dp-h360dp-land-xhdpi")
    fun phoneLandscapeUsesRail() {
        launch()
        Screenshots.capture(compose, "app-phone-landscape")
        compose.onNodeWithContentDescription("Terminal", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Keine Terminal-Sitzung").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "de-rDE-w1280dp-h800dp-land-xhdpi")
    fun firstRunOpensSetupWizardOnce() {
        launch(firstRun = true)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("SCHRITT 1 VON 15").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Arch Linux einrichten").assertIsDisplayed()
        compose.onNodeWithText("Gut zu wissen".uppercase()).assertIsDisplayed()
        Screenshots.capture(compose, "wizard-first-run")
        compose.onNodeWithText("Weiter").performClick()
        compose.onNodeWithText("SCHRITT 2 VON 15").assertIsDisplayed()
        compose.onNodeWithText("Schließen").performClick()
        compose.waitForIdle()
        // Zurück im Gerüst; über das Dashboard lässt sich der Assistent erneut öffnen.
        compose.onNodeWithText("Noch keine Linux-Instanz").assertIsDisplayed()
        compose.onNodeWithText("Instanz anlegen").performClick()
        compose.onNodeWithText("SCHRITT 1 VON 15").assertIsDisplayed()
    }
}
