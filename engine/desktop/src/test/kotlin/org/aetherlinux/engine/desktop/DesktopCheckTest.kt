package org.aetherlinux.engine.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopCheckTest {
    @Test
    fun parsesCompleteInstallation() {
        val check = DesktopCheck.parse(listOf("MISSING=", "AUDIO_MISSING=", "PLASMA_MISSING=", "RENDER_NODE=", "TIGERVNC=TigerVNC 1.15.0"))!!
        assertTrue(check.installed(DesktopSessionType.OPENBOX))
        assertTrue(check.installed(DesktopSessionType.PLASMA))
        assertTrue(check.audioInstalled)
        assertFalse(check.hardwareAcceleration)
        assertEquals("TigerVNC 1.15.0", check.tigerVnc)
    }

    @Test
    fun parsesMissingProgramsAndRenderNode() {
        val check = DesktopCheck.parse(
            listOf("noise", "MISSING=Xvnc dolphin", "AUDIO_MISSING=pulseaudio pactl", "RENDER_NODE=/dev/dri/renderD128", "TIGERVNC=",
                "PLASMA_MISSING=kwin_wayland_wrapper libei-1.0"),
        )!!
        assertEquals(listOf("Xvnc", "dolphin"), check.missing)
        assertEquals(listOf("kwin_wayland_wrapper", "libei-1.0"), check.missingFor(DesktopSessionType.PLASMA))
        assertFalse(check.installed(DesktopSessionType.OPENBOX))
        assertEquals(listOf("pulseaudio", "pactl"), check.audioMissing)
        assertTrue(check.hardwareAcceleration)
        assertNull(check.tigerVnc)
    }

    @Test
    fun rejectsUnrelatedOutput() {
        assertNull(DesktopCheck.parse(listOf("bash: aether-desktop: command not found")))
        // Skript ohne Plasma-Prüfung (veraltet) gilt als ungültig, nicht als „installiert“.
        assertNull(DesktopCheck.parse(listOf("MISSING=", "AUDIO_MISSING=")))
    }
}
