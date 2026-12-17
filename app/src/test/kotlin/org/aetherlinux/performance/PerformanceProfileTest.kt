package org.aetherlinux.performance

import org.aetherlinux.desktop.DesktopSettings
import org.aetherlinux.engine.desktop.DesktopOptions
import org.aetherlinux.engine.terminal.TerminalSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PerformanceProfileTest {
    @Test
    fun defaultsAreBalanced() {
        assertEquals(PerformanceProfile.BALANCED, PerformanceProfile.DEFAULT)
        assertEquals(PerformanceProfile.BALANCED, PerformanceProfile.matching(DesktopSettings(), TerminalSettings()))
    }

    @Test
    fun applyingAProfileMakesItMatch() {
        PerformanceProfile.entries.forEach { p ->
            val d = p.applyTo(DesktopSettings(scale = 2f, keymap = "us"))
            val t = p.applyTo(TerminalSettings(fontSizeSp = 18))
            assertEquals(p, PerformanceProfile.matching(d, t))
            // Nur Profilwerte ändern sich.
            assertEquals(2f, d.scale)
            assertEquals(18, t.fontSizeSp)
            // Jede Bildrate ist für die Sitzung gültig.
            DesktopOptions(frameRate = d.frameRate, animations = d.animations)
        }
    }

    @Test
    fun manualChangeMeansCustom() {
        val d = PerformanceProfile.BATTERY_SAVER.applyTo(DesktopSettings())
        val t = PerformanceProfile.BATTERY_SAVER.applyTo(TerminalSettings())
        assertNull(PerformanceProfile.matching(d.copy(frameRate = 60), t))
        assertNull(PerformanceProfile.matching(d, t.copy(scrollbackLines = 50_000)))
    }

    @Test
    fun scrollbackWithinTerminalLimits() {
        PerformanceProfile.entries.forEach { assert(it.scrollbackLines in 100..TerminalSettings.MAX_SCROLLBACK) }
    }
}
