package org.aetherlinux.engine.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DesktopSessionConfigTest {
    @Test
    fun `session_conf enthält geprüfte Werte`() {
        val conf = DesktopSession.sessionConfig(DisplayMode(1600, 1000, 1.5f), DesktopOptions(audio = true, keymap = "de"))
        assertEquals("WIDTH=1600\nHEIGHT=1000\nDPI=144\nAUDIO=1\nKEYMAP=de\n", conf)
    }

    @Test
    fun `ungültiges Tastaturlayout wird abgelehnt`() {
        assertThrows(IllegalArgumentException::class.java) { DesktopOptions(keymap = "de;rm -rf /") }
        DesktopOptions(keymap = "de(nodeadkeys)")
    }

    @Test
    fun `DPI folgt der Skalierung`() {
        assertEquals(96, DisplayMode(800, 600, 1f).dpi)
        assertEquals(168, DisplayMode(800, 600, 1.75f).dpi)
    }

    @Test
    fun `Benutzerskalierung überschreibt die Pixeldichte`() {
        assertEquals(2f, DisplayModeCalculator.forWindow(1280, 800, 160, userScale = 2f).scale)
        assertEquals(1.25f, DisplayModeCalculator.forWindow(1280, 800, 160, userScale = 1.3f).scale)
    }
}
