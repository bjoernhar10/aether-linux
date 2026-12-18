package org.aetherlinux.engine.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DesktopSessionConfigTest {
    @Test
    fun `session_conf enthält geprüfte Werte`() {
        val conf = DesktopSession.sessionConfig(DisplayMode(1600, 1000, 1.5f), DesktopOptions(audio = true, keymap = "de"))
        assertEquals("WIDTH=1600\nHEIGHT=1000\nDPI=144\nAUDIO=1\nKEYMAP=de\nFPS=30\nANIMATIONS=0\nSESSION=plasma\nRENDER=software\nEFFECTS=reduced\nINDEXING=0\nSERVICES=minimal\nMIC=0\n", conf)
        val fast = DesktopSession.sessionConfig(DisplayMode(800, 600, 1f), DesktopOptions(frameRate = 60, animations = true, session = DesktopSessionType.OPENBOX, render = RenderBackend.VIRGL, effects = DesktopEffects.OFF, indexing = true, slimServices = false))
        assertEquals(true, fast.endsWith("FPS=60\nANIMATIONS=1\nSESSION=openbox\nRENDER=virgl\nEFFECTS=off\nINDEXING=1\nSERVICES=full\nMIC=0\n"))
    }

    @Test
    fun `Mikrofon nur mit Audio`() {
        val mode = DisplayMode(800, 600, 1f)
        assertEquals(true, DesktopSession.sessionConfig(mode, DesktopOptions(audio = true, microphone = true)).endsWith("MIC=1\n"))
        assertEquals(true, DesktopSession.sessionConfig(mode, DesktopOptions(audio = false, microphone = true)).endsWith("MIC=0\n"))
    }

    @Test
    fun `Desktop-IDs werden geprüft`() {
        listOf("org.kde.kate.desktop", "firefox.desktop", "libreoffice-writer.desktop").forEach { assertEquals(true, DesktopSession.DESKTOP_ID.matches(it)) }
        listOf("../x.desktop", "a b.desktop", "x.desktop;rm", ".hidden.desktop", "kate").forEach { assertEquals(false, DesktopSession.DESKTOP_ID.matches(it)) }
    }

    @Test
    fun `Bildrate ausserhalb des Bereichs wird abgelehnt`() {
        assertThrows(IllegalArgumentException::class.java) { DesktopOptions(frameRate = 0) }
        assertThrows(IllegalArgumentException::class.java) { DesktopOptions(frameRate = 240) }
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
