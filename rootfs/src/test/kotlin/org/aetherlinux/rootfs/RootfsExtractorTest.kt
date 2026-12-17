package org.aetherlinux.rootfs

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.PosixFilePermission
import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RootfsExtractorTest {
    @get:Rule val tmp = TemporaryFolder()

    private sealed interface E {
        val name: String
        data class Dir(override val name: String, val mode: Int = 0b111_101_101) : E
        data class Reg(override val name: String, val content: String, val mode: Int = 0b110_100_100) : E
        data class Sym(override val name: String, val target: String) : E
        data class Hard(override val name: String, val target: String) : E
        data class Fifo(override val name: String) : E
    }

    private fun archive(vararg entries: E): File {
        val file = tmp.newFile("a.tar.gz")
        TarArchiveOutputStream(GzipCompressorOutputStream(file.outputStream())).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            for (e in entries) {
                when (e) {
                    is E.Dir -> tar.putArchiveEntry(TarArchiveEntry(e.name.trimEnd('/') + "/").apply { mode = e.mode or 0x4000 }).also { tar.closeArchiveEntry() }
                    is E.Reg -> {
                        val bytes = e.content.toByteArray()
                        tar.putArchiveEntry(TarArchiveEntry(e.name).apply { size = bytes.size.toLong(); mode = e.mode or 0x8000 })
                        tar.write(bytes)
                        tar.closeArchiveEntry()
                    }
                    is E.Sym -> tar.putArchiveEntry(TarArchiveEntry(e.name, TarConstants.LF_SYMLINK).apply { linkName = e.target }).also { tar.closeArchiveEntry() }
                    is E.Hard -> tar.putArchiveEntry(TarArchiveEntry(e.name, TarConstants.LF_LINK).apply { linkName = e.target }).also { tar.closeArchiveEntry() }
                    is E.Fifo -> tar.putArchiveEntry(TarArchiveEntry(e.name, TarConstants.LF_FIFO)).also { tar.closeArchiveEntry() }
                }
            }
        }
        return file
    }

    private val out get() = File(tmp.root, "rootfs")

    @Test
    fun `extracts files, directories, symlinks and hardlinks`() = runTest {
        val stats = RootfsExtractor().extract(
            archive(
                E.Dir("./"),
                E.Dir("./usr/bin"),
                E.Reg("./usr/bin/tool", "#!/bin/sh\n", 0b111_101_101),
                E.Sym("./bin", "usr/bin"),
                E.Sym("./etc/resolv.conf", "/run/systemd/resolve/stub-resolv.conf"),
                E.Hard("./usr/bin/tool2", "./usr/bin/tool"),
                E.Fifo("./run/fifo"),
            ),
            out,
        )
        assertEquals("#!/bin/sh\n", File(out, "usr/bin/tool2").readText())
        assertFalse(Files.isSymbolicLink(File(out, "usr/bin/tool2").toPath()))
        assertEquals("usr/bin", Files.readSymbolicLink(File(out, "bin").toPath()).toString())
        assertTrue(Files.isSymbolicLink(File(out, "etc/resolv.conf").toPath()))
        assertTrue(Files.getPosixFilePermissions(File(out, "usr/bin/tool").toPath()).contains(PosixFilePermission.OWNER_EXECUTE))
        assertEquals(1L, stats.skippedSpecial)
        assertEquals(1L, stats.hardlinksCopied)
        assertTrue(stats.rejected.isEmpty())
    }

    @Test
    fun `backslash in names is kept, not turned into directories`() = runTest {
        // Arch-Tarball: usr/lib/systemd/system/system-systemd\x2dcryptsetup.slice
        val name = "usr/lib/systemd/system/system-systemd\\x2dcryptsetup.slice"
        val stats = RootfsExtractor().extract(archive(E.Dir("usr/lib/systemd/system"), E.Reg(name, "unit")), out)
        assertEquals(emptyList<String>(), stats.rejected)
        assertEquals("unit", File(out, name).readText())
        assertFalse(File(out, "usr/lib/systemd/system/system-systemd").exists())
    }

    @Test
    fun `path traversal is rejected`() = runTest {
        val stats = RootfsExtractor().extract(archive(E.Reg("../escape", "x"), E.Reg("./ok", "y")), out)
        assertFalse(File(tmp.root, "escape").exists())
        assertEquals(listOf("../escape"), stats.rejected)
        assertEquals("y", File(out, "ok").readText())
    }

    @Test
    fun `writing through a symlink is rejected`() = runTest {
        val outside = tmp.newFolder("outside")
        val stats = RootfsExtractor().extract(
            archive(E.Sym("./evil", outside.absolutePath), E.Reg("./evil/pwned", "x"), E.Hard("./h", "./evil/pwned")),
            out,
        )
        assertFalse(File(outside, "pwned").exists())
        assertEquals(listOf("./evil/pwned", "./h"), stats.rejected)
    }

    @Test
    fun `file entry replaces a symlink instead of writing through it`() = runTest {
        val outside = tmp.newFile("victim")
        outside.writeText("original")
        val stats = RootfsExtractor().extract(archive(E.Sym("./link", outside.absolutePath), E.Reg("./link", "neu")), out)
        assertEquals("original", outside.readText())
        assertFalse(Files.isSymbolicLink(File(out, "link").toPath()))
        assertEquals("neu", File(out, "link").readText())
        assertTrue(stats.rejected.isEmpty())
    }

    @Test
    fun `relative symlink escaping the rootfs is rejected`() = runTest {
        val stats = RootfsExtractor().extract(archive(E.Sym("./a/b", "../../../etc")), out)
        assertFalse(Files.exists(File(out, "a/b").toPath(), LinkOption.NOFOLLOW_LINKS))
        assertEquals(1, stats.rejected.size)
    }

    @Test
    fun `setuid is stripped and read-only directories are filled`() = runTest {
        RootfsExtractor().extract(
            archive(E.Dir("./ro", 0b101_101_101), E.Reg("./ro/f", "x"), E.Reg("./su", "x", 0b100_111_101_101)),
            out,
        )
        assertEquals("x", File(out, "ro/f").readText())
        val dirPerms = Files.getPosixFilePermissions(File(out, "ro").toPath())
        assertTrue(PosixFilePermission.OWNER_WRITE in dirPerms) // Eigentümer behält Schreibrecht
        val suPerms = Files.getPosixFilePermissions(File(out, "su").toPath())
        assertEquals(RootfsExtractor.toPermissions(0b111_101_101), suPerms)
    }
}
