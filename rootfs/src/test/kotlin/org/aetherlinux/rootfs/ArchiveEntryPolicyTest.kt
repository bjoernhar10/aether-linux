package org.aetherlinux.rootfs

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveEntryPolicyTest {
    @Test
    fun normalizesRegularPaths() {
        assertEquals("usr/bin/bash", ArchiveEntryPolicy.sanitize("./usr/bin/bash"))
        assertEquals("etc/pacman.conf", ArchiveEntryPolicy.sanitize("etc//pacman.conf"))
        assertEquals("var/lib", ArchiveEntryPolicy.sanitize("/var/lib/"))
    }

    @Test
    fun rejectsTraversalAndGarbage() {
        assertNull(ArchiveEntryPolicy.sanitize("../evil"))
        assertNull(ArchiveEntryPolicy.sanitize("usr/../../evil"))
        assertNull(ArchiveEntryPolicy.sanitize(""))
        assertNull(ArchiveEntryPolicy.sanitize("./"))
        assertNull(ArchiveEntryPolicy.sanitize("a\u0000b"))
    }

    @Test
    fun backslashIsAnOrdinaryNameCharacter() {
        // Linux/tar trennen nur mit '/'; systemd-Units heißen z. B. system-systemd\x2dcryptsetup.slice
        assertEquals(
            "usr/lib/systemd/system/system-systemd\\x2dcryptsetup.slice",
            ArchiveEntryPolicy.sanitize("./usr/lib/systemd/system/system-systemd\\x2dcryptsetup.slice"),
        )
        // „..“ zwischen Backslashes ist Teil eines einzelnen Namens, kein Verzeichniswechsel
        assertEquals("usr\\..\\..\\evil", ArchiveEntryPolicy.sanitize("usr\\..\\..\\evil"))
    }

    @Test
    fun symlinkRules() {
        assertTrue(ArchiveEntryPolicy.isSafeSymlink("usr/lib/libz.so", "libz.so.1"))
        assertTrue(ArchiveEntryPolicy.isSafeSymlink("bin", "usr/bin"))
        assertTrue(ArchiveEntryPolicy.isSafeSymlink("usr/lib/x", "/usr/lib/y"))
        assertTrue(ArchiveEntryPolicy.isSafeSymlink("usr/lib/x", "../share/y"))
        assertFalse(ArchiveEntryPolicy.isSafeSymlink("usr/x", "../../../etc"))
        assertFalse(ArchiveEntryPolicy.isSafeSymlink("x", ""))
    }

    @Test
    fun layoutUsesCompletionMarker() {
        val dir = Files.createTempDirectory("rootfs").toFile()
        val layout = RootfsLayout(dir)
        assertFalse(layout.isInstalled)
        layout.completionMarker.writeText("ok")
        assertTrue(layout.isInstalled)
        dir.deleteRecursively()
    }

    @Test
    fun officialSourceIsAarch64() {
        assertEquals("aarch64", RootfsSource.ARCH_LINUX_ARM_AARCH64.architecture)
    }
}
