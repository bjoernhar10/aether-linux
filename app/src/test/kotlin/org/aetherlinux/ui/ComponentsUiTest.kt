package org.aetherlinux.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.aetherlinux.ui.components.MetricPreview
import org.aetherlinux.ui.components.PanelPreview
import org.aetherlinux.ui.components.QuickActionPreview
import org.aetherlinux.ui.components.StatusPreview
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Rendert die Komponenten-Vorschauen (damit bleiben sie lauffähig). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w420dp-h900dp-xhdpi")
class ComponentsUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun status() {
        compose.setContent { StatusPreview() }
        compose.onNodeWithText("Läuft").assertIsDisplayed()
        Screenshots.capture(compose, "components-status")
    }

    @Test
    fun metric() {
        compose.setContent { MetricPreview() }
        compose.onNodeWithText("412 MB").assertIsDisplayed()
        Screenshots.capture(compose, "components-metric")
    }

    @Test
    fun quickActions() {
        compose.setContent { QuickActionPreview() }
        compose.onNodeWithText("Terminal öffnen").assertIsDisplayed()
        Screenshots.capture(compose, "components-quick")
    }

    @Test
    fun panel() {
        compose.setContent { PanelPreview() }
        compose.onNodeWithText("aarch64").assertIsDisplayed()
        Screenshots.capture(compose, "components-panel")
    }
}
