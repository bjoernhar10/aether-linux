package org.aetherlinux.runtime.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppCatalogTest {
    @Test
    fun scriptsAndStatus() {
        val firefox = AppCatalog.APPS.single { it.id == "firefox" }
        assertEquals("pacman -Syu --needed --noconfirm firefox", AppCatalog.installScript(firefox))
        assertEquals("pacman -Rns --noconfirm firefox", AppCatalog.removeScript(firefox))
        assertThrows(IllegalArgumentException::class.java) { AppCatalog.removeScript(AppCatalog.APPS.single { it.id == "kate" }) }
        val s = AppCatalog.parseStatus(listOf("A:firefox", "A:kate", "I:kate", "noise"))
        assertEquals(setOf("firefox", "kate"), s.available)
        assertEquals(setOf("kate"), s.installed)
    }

    @Test
    fun pacmanProgress() {
        assertEquals(PacmanProgress.Step("Installieren", 3, 12), PacmanProgress().parse("( 3/12) installing firefox"))
        assertEquals(0.25f, PacmanProgress().parse("(1/4) upgrading glibc")!!.fraction)
        assertEquals("Schlüssel prüfen", PacmanProgress().parse("(2/2) checking keys in keyring")!!.phase)
        assertEquals("Entfernen", PacmanProgress().parse("(1/1) removing filezilla")!!.phase)
        assertEquals("Herunterladen", PacmanProgress().parse(":: Retrieving packages...")!!.phase)
        assertNull(PacmanProgress().parse("warning: something"))
    }

    @Test
    fun `zaehlt die Ausgabe ohne Terminal`() {
        val p = PacmanProgress()
        assertNull(p.parse("Packages (2) libfilezilla-1:0.60.1-1  filezilla-3.72.1-3"))
        assertEquals(PacmanProgress.Step("Herunterladen", 1, 2), p.parse(" filezilla-3.72.1-3-aarch64 downloading..."))
        p.parse(" libfilezilla-1:0.60.1-1-aarch64 downloading...")
        assertEquals(0.5f, p.parse("installing libfilezilla...")!!.fraction)
        assertEquals(PacmanProgress.Step("Installieren", 2, 2), p.parse("installing filezilla..."))
        assertNull(p.parse("Optional dependencies for gssdp"))
    }
}
