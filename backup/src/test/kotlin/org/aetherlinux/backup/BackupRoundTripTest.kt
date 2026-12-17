package org.aetherlinux.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.aetherlinux.instance.InstanceConfig
import org.aetherlinux.rootfs.FileTrees
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupRoundTripTest {
    @get:Rule val tmp = TemporaryFolder()

    private val info = BackupInstanceInfo(
        id = "arch",
        name = "Mein Arch",
        sourceId = "archlinuxarm-aarch64",
        createdAtMillis = 1_000,
        defaultUser = "aether",
        config = InstanceConfig(hostname = "tab", environment = mapOf("EDITOR" to "vim")),
        distribution = "archlinuxarm",
        architecture = "aarch64",
    )

    private fun mtime(path: Path, seconds: Long) =
        Files.setLastModifiedTime(path, FileTime.from(seconds, TimeUnit.SECONDS))

    /** Ein kleines RootFS mit allen relevanten Sonderfällen. */
    private fun sampleRootfs(): Path {
        val root = tmp.newFolder("rootfs").toPath()
        val usr = Files.createDirectories(root.resolve("usr/bin"))
        Files.createDirectories(root.resolve("usr/lib"))
        Files.writeString(root.resolve("usr/lib/os-release"), "ID=archarm\n")
        // Backslash ist unter Linux ein normales Namenszeichen (systemd-Units)
        Files.writeString(root.resolve("usr/lib/system-systemd\\x2dcryptsetup.slice"), "[Unit]\n")
        Files.createDirectories(root.resolve("etc"))
        Files.createSymbolicLink(root.resolve("etc/os-release"), Paths.get("../usr/lib/os-release"))
        Files.createSymbolicLink(root.resolve("bin"), Paths.get("usr/bin"))
        Files.createSymbolicLink(root.resolve("etc/localtime"), Paths.get("/usr/share/zoneinfo/Europe/Berlin")) // absolut, hängend
        Files.createSymbolicLink(root.resolve("etc/dangling"), Paths.get("does-not-exist"))
        val bash = usr.resolve("bash")
        Files.write(bash, ByteArray(300_000) { (it * 31).toByte() })
        Files.setPosixFilePermissions(bash, PosixFilePermissions.fromString("rwxr-xr-x"))
        val shadow = root.resolve("etc/shadow")
        Files.writeString(shadow, "root:*:1::::::\n")
        Files.setPosixFilePermissions(shadow, PosixFilePermissions.fromString("rw-------"))
        Files.createDirectories(root.resolve("var/empty"))
        Files.createDirectories(root.resolve("tmp"))
        Files.createDirectories(root.resolve("home/aether/Ünïcödé ordner"))
        Files.writeString(root.resolve("home/aether/Ünïcödé ordner/datei mit leerzeichen.txt"), "hallo")
        val longName = "x".repeat(120) + "/" + "y".repeat(150)
        Files.createDirectories(root.resolve("home/aether/" + longName).parent)
        Files.writeString(root.resolve("home/aether/$longName"), "lang")
        Files.write(root.resolve("home/aether/empty"), ByteArray(0))
        // PRoot-Hardlink-Ersatz (--link2symlink) und Meta-Dateien sind normale Dateien/Symlinks
        Files.writeString(root.resolve("usr/lib/.l2s.libfoo.so0001"), "ELF")
        Files.createSymbolicLink(root.resolve("usr/lib/libfoo.so"), Paths.get("/usr/lib/.l2s.libfoo.so0001"))
        Files.writeString(root.resolve("usr/lib/.proot-meta-file.foo"), "meta")
        // schreibgeschütztes Verzeichnis mit Inhalt und ein für den Eigentümer unlesbares Verzeichnis
        val ro = Files.createDirectories(root.resolve("usr/share/ro"))
        Files.writeString(ro.resolve("file"), "ro")
        Files.setPosixFilePermissions(ro, PosixFilePermissions.fromString("r-xr-xr-x"))
        val locked = Files.createDirectories(root.resolve("root/locked"))
        Files.writeString(locked.resolve("secret"), "s")
        Files.setPosixFilePermissions(locked.resolve("secret"), PosixFilePermissions.fromString("---------"))
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"))
        mtime(bash, 1_600_000_000)
        mtime(root.resolve("usr/bin"), 1_500_000_000)
        Files.writeString(root.resolve(".aether-installed"), "archlinuxarm-aarch64\n")
        return root
    }

    private suspend fun backup(root: Path): Pair<ByteArray, BackupWriter.Result> {
        val out = ByteArrayOutputStream()
        val result = BackupWriter().write(root, info, "test", 2_000, out)
        return out.toByteArray() to result
    }

    @Test
    fun roundTripPreservesContentModesSymlinksAndTimes() = runTest {
        val root = sampleRootfs()
        val progress = ArrayList<BackupProgress>()
        val out = ByteArrayOutputStream()
        val written = BackupWriter().write(root, info, "test", 2_000, out) { progress += it }
        val bytes = out.toByteArray()
        assertTrue(progress.any { it.phase == BackupProgress.Phase.WRITING })
        assertEquals(1f, progress.last().fraction)
        // Quelle unverändert (vorübergehend geänderte Rechte zurückgesetzt)
        assertEquals("---------", PosixFilePermissions.toString(Files.getPosixFilePermissions(root.resolve("root/locked"))))

        val reader = BackupReader()
        assertEquals(info, reader.readManifest(ByteArrayInputStream(bytes)).instance)
        val verified = reader.verify(ByteArrayInputStream(bytes))
        assertEquals(written.integrity, verified.integrity)

        val target = tmp.root.toPath().resolve("restored")
        val result = reader.restore(ByteArrayInputStream(bytes), target)
        assertEquals(emptyList<String>(), result.rejectedSymlinks)
        assertTreesEqual(root, target)
        assertEquals("../usr/lib/os-release", Files.readSymbolicLink(target.resolve("etc/os-release")).toString())
        assertEquals("/usr/share/zoneinfo/Europe/Berlin", Files.readSymbolicLink(target.resolve("etc/localtime")).toString())
        assertEquals(1_600_000_000L, Files.getLastModifiedTime(target.resolve("usr/bin/bash")).to(TimeUnit.SECONDS))
        assertEquals(1_500_000_000L, Files.getLastModifiedTime(target.resolve("usr/bin")).to(TimeUnit.SECONDS))
        assertEquals("r-xr-xr-x", PosixFilePermissions.toString(Files.getPosixFilePermissions(target.resolve("usr/share/ro"))))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(target.resolve("etc/shadow"))))

        // Archiv-Metadaten: Eigentümer 0/0, POSIX-Tar, Manifest zuerst, Prüfeintrag zuletzt
        val names = ArrayList<String>()
        TarArchiveInputStream(GZIPInputStream(ByteArrayInputStream(bytes))).use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                names += e.name
                assertEquals(0L, e.longUserId)
                assertEquals(0L, e.longGroupId)
            }
        }
        assertEquals(BackupFormat.MANIFEST, names.first())
        assertEquals(BackupFormat.INTEGRITY, names.last())
        assertEquals("rootfs/", names[1])
        assertEquals(written.manifest.entries + 2, names.size.toLong())

        FileTrees.delete(target)
        assertFalse(Files.exists(target))
    }

    @Test
    fun backupIsDeterministic() = runTest {
        val root = sampleRootfs()
        assertEquals(backup(root).second.integrity, backup(root).second.integrity)
    }

    @Test
    fun skipsSocketsAndFifos() = runTest {
        val root = tmp.newFolder("withfifo").toPath()
        Files.writeString(root.resolve("a"), "a")
        val mk = ProcessBuilder("mkfifo", root.resolve("fifo").toString()).start()
        assertEquals(0, mk.waitFor())
        val (bytes, result) = backup(root)
        assertEquals(1L, result.manifest.skippedSpecial)
        val target = tmp.root.toPath().resolve("r")
        BackupReader().restore(ByteArrayInputStream(bytes), target)
        assertFalse(Files.exists(target.resolve("fifo"), LinkOption.NOFOLLOW_LINKS))
        assertEquals("a", Files.readString(target.resolve("a")))
    }

    @Test
    fun detectsFlippedContentByte() = runTest {
        val root = sampleRootfs()
        val (bytes, _) = backup(root)
        // Inhalt einer Datei im entpackten Tar verändern und neu komprimieren (gültiges gzip, falscher Inhalt)
        val tar = GZIPInputStream(ByteArrayInputStream(bytes)).readAllBytes()
        val marker = "hallo".toByteArray()
        val i = indexOf(tar, marker)
        assertTrue(i > 0)
        tar[i] = 'H'.code.toByte()
        val tampered = gzip(tar)
        expectIntegrityFailure { BackupReader().verify(ByteArrayInputStream(tampered)) }
        val target = tmp.root.toPath().resolve("t")
        expectIntegrityFailure { BackupReader().restore(ByteArrayInputStream(tampered), target) }
        assertFalse("staging must be removed", Files.exists(target))
    }

    @Test
    fun detectsCorruptedCompressedStream() = runTest {
        val (bytes, _) = backup(sampleRootfs())
        val corrupt = bytes.copyOf()
        corrupt[corrupt.size / 2] = (corrupt[corrupt.size / 2].toInt() xor 0x55).toByte()
        try {
            BackupReader().verify(ByteArrayInputStream(corrupt))
            fail("expected failure")
        } catch (e: java.io.IOException) {
            // IntegrityException oder ein Dekompressionsfehler – beides ist ein IOException
        }
    }

    @Test
    fun detectsTruncation() = runTest {
        val (bytes, _) = backup(sampleRootfs())
        for (len in listOf(bytes.size - 20, bytes.size * 3 / 4, 200)) {
            val target = tmp.root.toPath().resolve("trunc-$len")
            try {
                BackupReader().restore(ByteArrayInputStream(bytes.copyOf(len)), target)
                fail("truncated archive ($len) accepted")
            } catch (e: java.io.IOException) {
                assertFalse(Files.exists(target))
            }
        }
    }

    @Test
    fun rejectsMissingIntegrityEntryAndForeignArchives() = runTest {
        val (bytes, _) = backup(sampleRootfs())
        // Archiv ohne Prüfeintrag neu aufbauen
        val stripped = rewrite(bytes) { e -> e.name != BackupFormat.INTEGRITY }
        expectIntegrityFailure { BackupReader().verify(ByteArrayInputStream(stripped)) }

        // Fremdes tar.gz ohne Manifest
        val foreign = buildTar { tar ->
            val e = TarArchiveEntry("hello.txt").apply { size = 2 }
            tar.putArchiveEntry(e); tar.write("hi".toByteArray()); tar.closeArchiveEntry()
        }
        try {
            BackupReader().readManifest(ByteArrayInputStream(foreign))
            fail()
        } catch (e: UnsupportedBackupException) {
        }
        try {
            BackupReader().readManifest(ByteArrayInputStream("kein gzip".toByteArray()))
            fail()
        } catch (e: UnsupportedBackupException) {
        }
    }

    @Test
    fun rejectsNewerFormatVersion() = runTest {
        val manifest = BackupManifest(formatVersion = 99, createdAtMillis = 0, creator = "x", instance = info, entries = 1, contentBytes = 0)
        val bytes = buildTar { tar -> putBytes(tar, BackupFormat.MANIFEST, BackupFormat.json.encodeToString(BackupManifest.serializer(), manifest).toByteArray()) }
        try {
            BackupReader().readManifest(ByteArrayInputStream(bytes))
            fail()
        } catch (e: UnsupportedBackupException) {
            assertTrue(e.message!!.contains("neueren"))
        }
    }

    @Test
    fun rejectsPathTraversalAndSymlinkParents() = runTest {
        val manifest = BackupManifest(createdAtMillis = 0, creator = "x", instance = info, entries = 3, contentBytes = 1)
        val mBytes = BackupFormat.json.encodeToString(BackupManifest.serializer(), manifest).toByteArray()
        for (evil in listOf("rootfs/../escape", "rootfs/a/../../escape")) {
            val bytes = buildTar { tar ->
                putBytes(tar, BackupFormat.MANIFEST, mBytes)
                tar.putArchiveEntry(TarArchiveEntry("rootfs/", TarConstants.LF_DIR)); tar.closeArchiveEntry()
                putBytes(tar, evil, "x".toByteArray())
            }
            val target = tmp.root.toPath().resolve("evil")
            expectIntegrityFailure { BackupReader().restore(ByteArrayInputStream(bytes), target) }
            assertFalse(Files.exists(tmp.root.toPath().resolve("escape")))
            assertFalse(Files.exists(target))
        }
        // Datei „durch“ einen Symlink schreiben
        val outside = tmp.newFolder("outside").toPath()
        val bytes = buildTar { tar ->
            putBytes(tar, BackupFormat.MANIFEST, mBytes)
            tar.putArchiveEntry(TarArchiveEntry("rootfs/", TarConstants.LF_DIR)); tar.closeArchiveEntry()
            tar.putArchiveEntry(TarArchiveEntry("rootfs/link", TarConstants.LF_SYMLINK).apply { linkName = outside.toString() }); tar.closeArchiveEntry()
            putBytes(tar, "rootfs/link/pwned", "x".toByteArray())
        }
        expectIntegrityFailure { BackupReader().restore(ByteArrayInputStream(bytes), tmp.root.toPath().resolve("evil2")) }
        assertFalse(Files.exists(outside.resolve("pwned")))
    }

    @Test
    fun manifestLimitsAreEnforcedWhileWriting() = runTest {
        // Ein manipuliertes Archiv gibt wenig Speicherbedarf an (passiert die Platzprüfung)
        // und liefert dann mehr Daten bzw. Einträge – das Entpacken muss sofort abbrechen.
        val small = BackupManifest(createdAtMillis = 0, creator = "x", instance = info, entries = 2, contentBytes = 4)
        val mBytes = BackupFormat.json.encodeToString(BackupManifest.serializer(), small).toByteArray()
        val tooMuchData = buildTar { tar ->
            putBytes(tar, BackupFormat.MANIFEST, mBytes)
            tar.putArchiveEntry(TarArchiveEntry("rootfs/", TarConstants.LF_DIR)); tar.closeArchiveEntry()
            putBytes(tar, "rootfs/big", ByteArray(64 * 1024))
        }
        val target = tmp.root.toPath().resolve("bomb")
        expectIntegrityFailure { BackupReader().restore(ByteArrayInputStream(tooMuchData), target) }
        assertFalse(Files.exists(target))

        val tooManyEntries = buildTar { tar ->
            putBytes(tar, BackupFormat.MANIFEST, mBytes)
            tar.putArchiveEntry(TarArchiveEntry("rootfs/", TarConstants.LF_DIR)); tar.closeArchiveEntry()
            repeat(3) { i -> tar.putArchiveEntry(TarArchiveEntry("rootfs/d$i/", TarConstants.LF_DIR)); tar.closeArchiveEntry() }
        }
        expectIntegrityFailure { BackupReader().restore(ByteArrayInputStream(tooManyEntries), target) }
        assertFalse(Files.exists(target))
        expectIntegrityFailure { BackupReader().verify(ByteArrayInputStream(tooManyEntries)) }
    }

    @Test
    fun escapingRelativeSymlinksAreReportedNotCreated() = runTest {
        val root = tmp.newFolder("esc").toPath()
        Files.createSymbolicLink(root.resolve("up"), Paths.get("../../../../etc/passwd"))
        val (bytes, _) = backup(root)
        val target = tmp.root.toPath().resolve("esc-r")
        val result = BackupReader().restore(ByteArrayInputStream(bytes), target)
        assertEquals(listOf("/up -> ../../../../etc/passwd"), result.rejectedSymlinks)
        assertFalse(Files.exists(target.resolve("up"), LinkOption.NOFOLLOW_LINKS))
    }

    @Test
    fun insufficientSpaceIsReportedBeforeWriting() = runTest {
        val (bytes, _) = backup(sampleRootfs())
        val target = tmp.root.toPath().resolve("nospace")
        try {
            BackupReader().restore(ByteArrayInputStream(bytes), target, freeSpace = { 1024 })
            fail()
        } catch (e: InsufficientSpaceException) {
            assertTrue(e.requiredBytes > 1024)
        }
        assertFalse(Files.exists(target))
    }

    @Test
    fun cancellationCleansUpStaging() = runTest {
        val (bytes, _) = backup(sampleRootfs())
        val target = tmp.root.toPath().resolve("cancel")
        val job = Job()
        try {
            kotlinx.coroutines.withContext(job) {
                BackupReader().restore(ByteArrayInputStream(bytes), target) { job.cancel() }
            }
            fail("expected cancellation")
        } catch (e: CancellationException) {
        }
        assertFalse(Files.exists(target))
    }

    @Test
    fun swapReplacesRootfsAndRecoversAfterCrash() {
        val base = tmp.newFolder("inst").toPath()
        val rootfs = Files.createDirectories(base.resolve("rootfs"))
        Files.writeString(rootfs.resolve("old"), "old")
        val ro = Files.createDirectories(rootfs.resolve("ro"))
        Files.setPosixFilePermissions(ro, PosixFilePermissions.fromString("r-x------"))
        val staging = Files.createDirectories(RootfsSwap.stagingFor(rootfs))
        Files.writeString(staging.resolve("new"), "new")
        RootfsSwap.commit(staging, rootfs)
        assertEquals("new", Files.readString(rootfs.resolve("new")))
        assertFalse(Files.exists(rootfs.resolve("old")))
        assertFalse(Files.exists(RootfsSwap.backupFor(rootfs)))
        assertFalse(Files.exists(staging))

        // Absturz zwischen den beiden Umbenennungen simulieren
        Files.move(rootfs, RootfsSwap.backupFor(rootfs))
        Files.createDirectories(RootfsSwap.stagingFor(rootfs)).resolve("half").also { Files.writeString(it, "x") }
        assertTrue(RootfsSwap.recover(rootfs))
        assertEquals("new", Files.readString(rootfs.resolve("new")))
        assertFalse(Files.exists(RootfsSwap.stagingFor(rootfs)))
        assertFalse(RootfsSwap.recover(rootfs))
    }

    @Test
    fun namingUsesTarGz() {
        assertEquals("arch-20261216-120000.aether-backup.tar.gz", BackupNaming.fileName("arch", 1_797_422_400_000L))
    }

    // --- Hilfsfunktionen ---

    private suspend fun expectIntegrityFailure(block: suspend () -> Unit) {
        try {
            block()
            fail("expected IntegrityException")
        } catch (e: IntegrityException) {
            assertNotNull(e.message)
        }
    }

    private fun assertTreesEqual(expected: Path, actual: Path) {
        val a = snapshot(expected)
        val b = snapshot(actual)
        assertEquals(a.keys, b.keys)
        for ((k, v) in a) {
            val w = b.getValue(k)
            assertEquals("type $k", v.first, w.first)
            assertEquals("mode $k", v.second, w.second)
            assertArrayEquals("content $k", v.third, w.third)
        }
    }

    /** Pfad → (Typ, Rechte, Inhalt/Link-Ziel). Liest auch gesperrte Einträge über FileTrees. */
    private fun snapshot(root: Path): Map<String, Triple<Char, String, ByteArray>> {
        val map = sortedMapOf<String, Triple<Char, String, ByteArray>>()
        fun visit(p: Path, rel: String) {
            val attrs = FileTrees.attributesOrNull(p)!!
            when {
                attrs.isSymbolicLink -> map[rel] = Triple('l', "", Files.readSymbolicLink(p).toString().toByteArray())
                attrs.isDirectory -> {
                    map[rel] = Triple('d', PosixFilePermissions.toString(Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS)), ByteArray(0))
                    FileTrees.withOwnerAccess(p) { FileTrees.listChildren(p).forEach { visit(it, "$rel/${it.fileName}") } }
                }
                else -> map[rel] = Triple(
                    'f',
                    PosixFilePermissions.toString(Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS)),
                    FileTrees.withReadableFile(p) { Files.readAllBytes(p) },
                )
            }
        }
        visit(root, "")
        return map
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(bytes) } }.toByteArray()

    private fun buildTar(block: (TarArchiveOutputStream) -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        TarArchiveOutputStream(GZIPOutputStream(out)).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            block(tar)
        }
        return out.toByteArray()
    }

    private fun putBytes(tar: TarArchiveOutputStream, name: String, bytes: ByteArray) {
        tar.putArchiveEntry(TarArchiveEntry(name, TarConstants.LF_NORMAL).apply { size = bytes.size.toLong() })
        tar.write(bytes)
        tar.closeArchiveEntry()
    }

    /** Kopiert ein Archiv und lässt Einträge weg, für die [keep] false liefert. */
    private fun rewrite(bytes: ByteArray, keep: (TarArchiveEntry) -> Boolean): ByteArray = buildTar { out ->
        TarArchiveInputStream(GZIPInputStream(ByteArrayInputStream(bytes))).use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                if (!keep(e)) continue
                out.putArchiveEntry(e)
                if (e.isFile) tar.copyTo(out)
                out.closeArchiveEntry()
            }
        }
    }
}
