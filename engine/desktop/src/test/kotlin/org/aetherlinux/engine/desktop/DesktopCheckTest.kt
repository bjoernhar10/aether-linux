package org.aetherlinux.engine.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopCheckTest {
    @Test
    fun parsesCompleteInstallation() {
        val check = DesktopCheck.parse(listOf("MISSING=", "AUDIO_MISSING=", "RENDER_NODE=", "TIGERVNC=TigerVNC 1.15.0"))!!
        assertTrue(check.installed)
        assertTrue(check.audioInstalled)
        assertFalse(check.hardwareAcceleration)
        assertEquals("TigerVNC 1.15.0", check.tigerVnc)
    }

    @Test
    fun parsesMissingProgramsAndRenderNode() {
        val check = DesktopCheck.parse(
            listOf("noise", "MISSING=Xvnc dolphin", "AUDIO_MISSING=pulseaudio pactl", "RENDER_NODE=/dev/dri/renderD128", "TIGERVNC="),
        )!!
        assertEquals(listOf("Xvnc", "dolphin"), check.missing)
        assertEquals(listOf("pulseaudio", "pactl"), check.audioMissing)
        assertTrue(check.hardwareAcceleration)
        assertNull(check.tigerVnc)
    }

    @Test
    fun rejectsUnrelatedOutput() {
        assertNull(DesktopCheck.parse(listOf("bash: aether-desktop: command not found")))
    }
}
