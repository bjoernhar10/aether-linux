package org.aetherlinux.rootfs

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GuestFileSystemTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var root: File
    private lateinit var outside: File
    private lateinit var fs: GuestFileSystem

    @Before
    fun setUp() {
        root = tmp.newFolder("rootfs")
        outside = tmp.newFolder("android-private")
        File(outside, "secret").writeText("host")
        File(root, "home/aether").mkdirs()
        File(root, "home/aether/notes.txt").writeText("hallo\nwelt\n")
        File(root, "home/aether/.bashrc").writeText("# bash\n")
        File(root, "home/aether/Bilder").mkdirs()
        File(root, "usr/lib").mkdirs()
        File(root, "usr/lib/os-release").writeText("ID=arch\n")
        File(root, "etc").mkdirs()
        Files.createSymbolicLink(root.toPath().resolve("etc/os-release"), Paths.get("../usr/lib/os-release"))
        Files.createSymbolicLink(root.toPath().resolve("lib"), Paths.get("usr/lib"))
        // Absoluter Link: im Gast /usr/lib, auf dem Host wäre es ein Android-Pfad.
        Files.createSymbolicLink(root.toPath().resolve("abs"), Paths.get("/usr/lib"))
        // Link, der auf dem Host aus dem RootFS heraus zeigen würde
        Files.createSymbolicLink(root.toPath().resolve("home/aether/escape"), outside.toPath())
        Files.createSymbolicLink(root.toPath().resolve("home/aether/dangling"), Paths.get("nirgends"))
        fs = GuestFileSystem(root)
    }

    @Test
    fun listsDirectoriesFirstAndHidesDotFiles() = runTest {
        val names = fs.list("/home/aether").map { it.name }
        assertEquals(listOf("Bilder", "dangling", "escape", "notes.txt"), names)
        assertTrue(fs.list("/home/aether", showHidden = true).any { it.name == ".bashrc" })
        val notes = fs.list("/home/aether").first { it.name == "notes.txt" }
        assertEquals(GuestFileSystem.Type.FILE, notes.type)
        assertEquals(11L, notes.sizeBytes)
        assertEquals("/home/aether/notes.txt", notes.path)
    }

    @Test
    fun symlinksResolveInsideTheRootfs() = runTest {
        val etc = fs.list("/etc").single()
        assertEquals(GuestFileSystem.Type.SYMLINK, etc.type)
        assertEquals("../usr/lib/os-release", etc.linkTarget)
        assertEquals(GuestFileSystem.Type.FILE, etc.targetType)
        assertEquals("ID=arch\n", fs.readText("/etc/os-release").text)
        // Verzeichnis-Links werden zu kanonischen Pfaden
        assertEquals("/usr/lib", fs.canonicalDirectory("/lib"))
        assertEquals("/usr/lib", fs.canonicalDirectory("/abs"))
        assertTrue(fs.list("/").first { it.name == "lib" }.isDirectoryLike)
    }

    @Test
    fun absoluteHostLinkDoesNotEscape() = runTest {
        val escape = fs.stat("/home/aether/escape")
        // Gastsicht: /…/android-private existiert im RootFS nicht → hängend
        assertNull(escape.targetType)
        assertThrows(IOException::class.java) { fs.canonicalDirectory("/home/aether/escape") }
        assertThrows(IOException::class.java) { fs.readText("/home/aether/escape/secret") }
        assertNull(fs.stat("/home/aether/dangling").targetType)
    }

    @Test
    fun deletingASymlinkKeepsItsTarget() = runTest {
        fs.delete("/lib")
        assertFalse(Files.exists(root.toPath().resolve("lib"), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue(File(root, "usr/lib/os-release").isFile)
        fs.delete("/home/aether/escape")
        assertTrue(File(outside, "secret").isFile)
    }

    @Test
    fun createRenameDeleteWithValidation() = runTest {
        fs.createDirectory("/home/aether", "Projekte")
        assertTrue(File(root, "home/aether/Projekte").isDirectory)
        assertThrows(IOException::class.java) { fs.createDirectory("/home/aether", "Projekte") }
        assertThrows(GuestFileSystem.InvalidNameException::class.java) { fs.createDirectory("/home/aether", "a/b") }
        assertThrows(GuestFileSystem.InvalidNameException::class.java) { fs.createDirectory("/home/aether", "..") }
        assertThrows(GuestFileSystem.InvalidNameException::class.java) { fs.createDirectory("/home/aether", "") }
        fs.rename("/home/aether/Projekte", "Code")
        assertTrue(File(root, "home/aether/Code").isDirectory)
        assertThrows(IOException::class.java) { fs.rename("/home/aether/Code", "notes.txt") }
        File(root, "home/aether/Code/a").writeText("x")
        fs.delete("/home/aether/Code")
        assertFalse(File(root, "home/aether/Code").exists())
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { fs.delete("/") } }
    }

    @Test
    fun importWritesAtomicallyAndNeverOverwrites() = runTest {
        val entry = fs.importFile("/home/aether", "data.bin", ByteArrayInputStream(ByteArray(200_000) { it.toByte() }))
        assertEquals(200_000L, entry.sizeBytes)
        assertEquals("rw-r--r--", PosixFilePermissions.toString(Files.getPosixFilePermissions(root.toPath().resolve("home/aether/data.bin"))))
        assertThrows(IOException::class.java) {
            kotlinx.coroutines.runBlocking { fs.importFile("/home/aether", "data.bin", ByteArrayInputStream(ByteArray(1))) }
        }
        assertEquals("data (2).bin", fs.uniqueName("/home/aether", "data.bin"))
        // Abbruch hinterlässt keine Teildatei
        val failing = object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 10) 1 else throw CancellationException("abgebrochen")
            override fun read(b: ByteArray, off: Int, len: Int): Int = read().also { b[off] = it.toByte() }.let { 1 }
        }
        assertThrows(CancellationException::class.java) { kotlinx.coroutines.runBlocking { fs.importFile("/home/aether", "x", failing) } }
        val left = File(root, "home/aether").list()!!.toList()
        assertFalse("x" in left)
        assertTrue(left.none { it.contains("aether-partial") })
    }

    @Test
    fun textPreviewDetectsBinaryAndTruncates() {
        File(root, "bin.dat").writeBytes(byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 0, 1))
        assertTrue(fs.readText("/bin.dat").binary)
        File(root, "big.txt").writeText("ä".repeat(1000))
        val preview = fs.readText("/big.txt", maxBytes = 101)
        assertTrue(preview.truncated)
        assertFalse(preview.binary)
        assertEquals(2000L, preview.sizeBytes)
    }

    @Test
    fun pathsAndPermissions() {
        assertEquals("/home", fs.normalize("//home/./aether/../"))
        assertEquals("/", fs.normalize("/../.."))
        assertEquals("/home", fs.parent("/home/aether"))
        assertNull(fs.parent("/"))
        assertEquals(listOf("/" to "/", "home" to "/home", "aether" to "/home/aether"), fs.breadcrumbs("/home/aether"))
        assertEquals("drwxr-x---", GuestFileSystem.permissionString(GuestFileSystem.Type.DIRECTORY, 0b111_101_000))
        assertEquals("750", GuestFileSystem.octal(0b111_101_000))
        fs.chmod("/home/aether/notes.txt", 0b110_000_000)
        assertEquals("-rw-------", fs.stat("/home/aether/notes.txt").permissions)
    }
}
