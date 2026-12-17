package org.aetherlinux.rootfs

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileTreesTest {
    @get:Rule val tmp = TemporaryFolder()

    /**
     * Ohne root (CI, Android) ist der Inhalt eines 0000-Verzeichnisses nur
     * erreichbar, solange `u+rx` auf ihm gesetzt ist – auch beim Abstieg in
     * tiefere Ebenen, nicht nur beim Auflisten.
     */
    @Test
    fun lockedDirectoryIsTraversedCompletelyAndRestored() = runTest {
        val root = tmp.newFolder("r").toPath()
        val locked = Files.createDirectories(root.resolve("locked/inner"))
        Files.writeString(locked.resolve("deep"), "1234")
        val lockedDir = root.resolve("locked")
        Files.setPosixFilePermissions(lockedDir, PosixFilePermissions.fromString("---------"))

        val usage = FileTrees.usage(root)
        assertEquals(1L, usage.files)
        assertEquals(4L, usage.bytes)
        assertEquals(3L, usage.directories)
        assertEquals("---------", PosixFilePermissions.toString(Files.getPosixFilePermissions(lockedDir)))

        FileTrees.delete(root)
        assertFalse(Files.exists(root))
    }
}
