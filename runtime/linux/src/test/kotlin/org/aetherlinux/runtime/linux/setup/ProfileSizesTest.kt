package org.aetherlinux.runtime.linux.setup

import java.io.File
import java.nio.file.Files
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileSizesTest {

    private val sizes = ProfileSizes.bundled

    @Test
    fun `Paketlisten stimmen mit den Groessendaten und dem Werkzeug ueberein`() {
        val tool = Json.parseToJsonElement(File("../../tools/profile-sizes/profiles.json").readText()).jsonObject
        for (profile in InstallProfile.entries) {
            assertEquals(profile.packages, sizes.entry(profile).packages)
            assertEquals(profile.packages, tool.getValue(profile.id).jsonArray.map { it.jsonPrimitive.content })
        }
    }

    @Test
    fun `Profile sind kumulativ und Groessen steigen`() {
        val (min, dev, desk) = InstallProfile.entries
        assertTrue(dev.packages.containsAll(min.packages))
        assertTrue(desk.packages.containsAll(dev.packages))
        assertTrue(dev.components.containsAll(min.components))
        val e = InstallProfile.entries.map { sizes.estimate(it) }
        assertTrue(e[0].installedBytes < e[1].installedBytes && e[1].installedBytes < e[2].installedBytes)
        assertTrue(e.all { it.requiredFreeBytes >= it.peakBytes + ProfileSizes.RESERVE_BYTES })
        assertTrue(e.all { it.downloadBytes > sizes.archiveBytes })
    }

    @Test
    fun `Schaetzung folgt der dokumentierten Formel`() {
        val e = sizes.estimate(InstallProfile.DEVELOPER)
        val entry = sizes.entry(InstallProfile.DEVELOPER)
        val final = ProfileSizes.fs(sizes.rootfsInstalledBytes - sizes.kernelPackagesBytes) + ProfileSizes.fs(entry.installedBytes) + entry.downloadBytes
        assertEquals(final, e.installedBytes)
        assertEquals(maxOf(final, sizes.archiveBytes + ProfileSizes.fs(sizes.rootfsInstalledBytes)), e.peakBytes)
        assertEquals(sizes.generated, e.dataDate)
    }

    @Test
    fun `Desktop-Profil enthält Plasma und die Openbox-Sitzung und nennt die Grenzen`() {
        val desktop = InstallProfile.DESKTOP
        assertTrue(desktop.packages.containsAll(listOf("plasma-desktop", "plasma-workspace", "kwin", "xorg-xwayland", "libei", "tigervnc", "openbox")))
        assertFalse("plasma-meta" in desktop.packages)
        assertTrue(desktop.limitations.any { "ADR-043" in it && "nicht getestet" in it })
        assertTrue(desktop.verificationChecks.any { "kwin_wayland_wrapper" in it.script && "Xvnc" in it.script && "dolphin" in it.script })
    }

    @Test
    fun `Store speichert atomar und kuerzt das Protokoll`() {
        val dir = Files.createTempDirectory("store").toFile()
        try {
            val store = SetupStore(dir, maxLogBytes = 4_000)
            assertNull(store.load())
            val record = SetupRecord(instanceId = "x", profile = InstallProfile.DESKTOP, userName = "u", completedStages = setOf(SetupStage.DOWNLOAD))
            store.save(record)
            assertEquals(record, store.load())
            assertFalse(File(dir, "setup.json.tmp").exists())
            repeat(200) { i -> store.appendLog(listOf("zeile $i ".padEnd(40, '.'))) }
            assertTrue(store.logFile.length() <= 4_000)
            assertTrue(store.tail(1).single().startsWith("zeile 199"))
            File(dir, "setup.json").writeText("{kaputt")
            assertNull(store.load())
            store.clear()
            assertFalse(store.logFile.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
