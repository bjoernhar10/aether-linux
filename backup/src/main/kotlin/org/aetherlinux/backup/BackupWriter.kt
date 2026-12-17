package org.aetherlinux.backup

import java.io.FilterOutputStream
import java.io.OutputStream
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.aetherlinux.rootfs.FileTrees
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.gzip.GzipParameters

/**
 * Schreibt eine Sicherung eines RootFS als gzip-komprimiertes POSIX-Tar
 * (ADR-035). Die Instanz muss gestoppt sein, sonst ist das Ergebnis
 * inkonsistent – der Aufrufer ([org.aetherlinux.backup] in der App) sorgt
 * dafür.
 *
 * Gesichert werden Verzeichnisse, reguläre Dateien und Symlinks samt
 * Rechten (inkl. setuid/setgid/sticky, soweit lesbar) und Änderungszeit.
 * PRoot-Metadaten (`.l2s.*`-Hardlink-Ersatz, `.proot-meta-file.*`) sind
 * gewöhnliche Dateien und werden dadurch mitgesichert. Eigentümer werden
 * als 0/0 gespeichert: Auf Android gehören alle Dateien der App-UID; die
 * Eigentümer im Gast sind eine Emulation von PRoot pro Sitzung.
 * Sockets, FIFOs und Gerätedateien werden übersprungen und gezählt.
 */
class BackupWriter(private val compressionLevel: Int = 3) {

    data class Result(val manifest: BackupManifest, val integrity: BackupIntegrity, val compressedBytes: Long)

    suspend fun write(
        rootfs: Path,
        instance: BackupInstanceInfo,
        creator: String,
        createdAtMillis: Long,
        output: OutputStream,
        onProgress: (BackupProgress) -> Unit = {},
    ): Result {
        val root = rootfs.toAbsolutePath().normalize()
        val rootAttrs = FileTrees.attributesOrNull(root)
        if (rootAttrs == null || !rootAttrs.isDirectory) throw BackupException("RootFS nicht gefunden: $root")

        // 1. Zählen (für Manifest, Fortschritt und Speicherbedarf beim Wiederherstellen)
        onProgress(BackupProgress(BackupProgress.Phase.SCANNING))
        var totalEntries = 0L
        var totalBytes = 0L
        var skipped = 0L
        walk(root) { _, _, attrs ->
            when {
                attrs.isDirectory || attrs.isSymbolicLink -> totalEntries++
                attrs.isRegularFile -> {
                    totalEntries++
                    totalBytes += attrs.size()
                }
                else -> skipped++
            }
            if (totalEntries % 5_000 == 0L) onProgress(BackupProgress(BackupProgress.Phase.SCANNING, entriesDone = totalEntries))
        }

        val manifest = BackupManifest(
            createdAtMillis = createdAtMillis,
            creator = creator,
            instance = instance,
            entries = totalEntries,
            contentBytes = totalBytes,
            skippedSpecial = skipped,
        )
        val manifestBytes = BackupFormat.json.encodeToString(BackupManifest.serializer(), manifest).toByteArray(Charsets.UTF_8)
        val hasher = IntegrityHasher()
        hasher.manifest(manifestBytes)

        val counting = CountingOutputStream(output)
        val buffered = counting.buffered(BUFFER)
        val gzip = GzipCompressorOutputStream(buffered, GzipParameters().apply { compressionLevel = this@BackupWriter.compressionLevel })
        val tar = TarArchiveOutputStream(gzip, BUFFER).apply {
            setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            setAddPaxHeadersForNonAsciiNames(true)
        }
        val buffer = ByteArray(BUFFER)
        var doneEntries = 0L
        var lastReport = 0L
        fun report() = onProgress(BackupProgress(BackupProgress.Phase.WRITING, hasher.contentBytes, totalBytes, doneEntries, totalEntries))

        writeMetadata(tar, BackupFormat.MANIFEST, manifestBytes, createdAtMillis)

        // 2. Schreiben in derselben deterministischen Reihenfolge
        walk(root) { relative, path, attrs ->
            val name = BackupFormat.ROOTFS + relative
            val mode = modeOf(path, attrs)
            val mtime = attrs.lastModifiedTime().toInstant().epochSecond
            when {
                attrs.isDirectory -> {
                    val entry = TarArchiveEntry(if (relative.isEmpty()) name else "$name/", TarConstants.LF_DIR)
                    tar.putArchiveEntry(entry.withMeta(mode, mtime))
                    tar.closeArchiveEntry()
                    hasher.entry(IntegrityHasher.DIRECTORY, relative, mode, mtime, 0, "")
                }
                attrs.isSymbolicLink -> {
                    val target = Files.readSymbolicLink(path).toString()
                    val entry = TarArchiveEntry(name, TarConstants.LF_SYMLINK).apply { linkName = target }
                    tar.putArchiveEntry(entry.withMeta(mode, mtime))
                    tar.closeArchiveEntry()
                    hasher.entry(IntegrityHasher.SYMLINK, relative, mode, mtime, 0, target)
                }
                attrs.isRegularFile -> {
                    val size = attrs.size()
                    val entry = TarArchiveEntry(name, TarConstants.LF_NORMAL).apply { this.size = size }
                    tar.putArchiveEntry(entry.withMeta(mode, mtime))
                    hasher.entry(IntegrityHasher.FILE, relative, mode, mtime, size, "")
                    FileTrees.withReadableFile(path) {
                        Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                            var remaining = size
                            while (remaining > 0) {
                                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                                if (n < 0) throw BackupException("Datei wurde während der Sicherung verkürzt: /$relative")
                                tar.write(buffer, 0, n)
                                hasher.content(buffer, 0, n)
                                remaining -= n
                                if (hasher.contentBytes - lastReport >= REPORT_STEP) {
                                    lastReport = hasher.contentBytes
                                    report()
                                }
                            }
                            if (input.read() >= 0) throw BackupException("Datei wurde während der Sicherung verändert: /$relative")
                        }
                    }
                    tar.closeArchiveEntry()
                }
                else -> return@walk
            }
            doneEntries++
            if (doneEntries % 2_000 == 0L) report()
        }
        if (doneEntries != totalEntries) {
            throw BackupException("RootFS hat sich während der Sicherung verändert ($doneEntries statt $totalEntries Einträge)")
        }

        val integrity = BackupIntegrity(digest = hasher.hex(), entries = hasher.entries, contentBytes = hasher.contentBytes)
        writeMetadata(
            tar,
            BackupFormat.INTEGRITY,
            BackupFormat.json.encodeToString(BackupIntegrity.serializer(), integrity).toByteArray(Charsets.UTF_8),
            createdAtMillis,
        )
        tar.finish()
        gzip.finish()
        buffered.flush() // Ausgabestrom gehört dem Aufrufer und bleibt offen
        report()
        return Result(manifest, integrity, counting.count)
    }

    private fun writeMetadata(tar: TarArchiveOutputStream, name: String, bytes: ByteArray, mtimeMillis: Long) {
        val entry = TarArchiveEntry(name, TarConstants.LF_NORMAL).apply { size = bytes.size.toLong() }
        tar.putArchiveEntry(entry.withMeta(0b110_100_100, TimeUnit.MILLISECONDS.toSeconds(mtimeMillis)))
        tar.write(bytes)
        tar.closeArchiveEntry()
    }

    private fun TarArchiveEntry.withMeta(mode: Int, mtimeSeconds: Long): TarArchiveEntry = apply {
        this.mode = (this.mode and TYPE_BITS) or (mode and 0xFFF)
        lastModifiedTime = FileTime.from(mtimeSeconds, TimeUnit.SECONDS)
        userId = 0
        groupId = 0
        userName = "root"
        groupName = "root"
    }

    /**
     * Rechte inkl. Sonderbits, wenn das Dateisystem sie liefert (`unix:mode`),
     * sonst die neun POSIX-Rechtebits. Symlinks haben immer 0777.
     */
    private fun modeOf(path: Path, attrs: BasicFileAttributes): Int {
        if (attrs.isSymbolicLink) return 0b111_111_111
        val unix = runCatching { Files.getAttribute(path, "unix:mode", LinkOption.NOFOLLOW_LINKS) as Int }.getOrNull()
        if (unix != null) return unix and 0xFFF
        val perms = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
        return PERMISSION_BITS.foldIndexed(0) { i, acc, p -> if (p in perms) acc or (0b100_000_000 shr i) else acc }
    }

    /** Tiefensuche, Verzeichnis vor Inhalt, Kinder nach Namen sortiert; folgt keinen Symlinks. */
    private suspend fun walk(root: Path, visit: suspend (relative: String, path: Path, attrs: BasicFileAttributes) -> Unit) {
        suspend fun recurse(path: Path, relative: String) {
            coroutineContext.ensureActive()
            val attrs = FileTrees.attributesOrNull(path) ?: return
            visit(relative, path, attrs)
            if (attrs.isDirectory) {
                try {
                    // u+rx bleibt für den ganzen Teilbaum gesetzt: Kinder eines
                    // 0000-Verzeichnisses sind nur mit x auf ihm erreichbar.
                    FileTrees.withOwnerAccess(path) {
                        for (child in FileTrees.listChildren(path)) {
                            val name = child.fileName.toString()
                            recurse(child, if (relative.isEmpty()) name else "$relative/$name")
                        }
                    }
                } catch (e: AccessDeniedException) {
                    throw BackupException("Verzeichnis nicht lesbar: /$relative", e)
                }
            }
        }
        recurse(root, "")
    }

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var count = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            count += len
        }
    }

    internal companion object {
        const val BUFFER = 64 * 1024
        const val REPORT_STEP = 4L * 1024 * 1024
        const val TYPE_BITS = 0xF000

        val PERMISSION_BITS = listOf(
            PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE,
            PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE,
        )

        fun toPermissions(mode: Int): Set<PosixFilePermission> =
            PERMISSION_BITS.filterIndexedTo(HashSet()) { index, _ -> mode and (0b100_000_000 shr index) != 0 }
    }
}
