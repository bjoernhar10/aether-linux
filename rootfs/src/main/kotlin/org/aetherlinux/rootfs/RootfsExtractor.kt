package org.aetherlinux.rootfs

import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermission
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream

/** Fortschritt beim Entpacken: gelesene komprimierte Bytes und verarbeitete Einträge. */
data class ExtractProgress(val compressedBytesRead: Long, val compressedBytesTotal: Long, val entries: Long)

/** Ergebnis einer Extraktion. */
data class ExtractStats(
    val entries: Long = 0,
    val files: Long = 0,
    val directories: Long = 0,
    val symlinks: Long = 0,
    val hardlinksCopied: Long = 0,
    val bytesWritten: Long = 0,
    /** Gerätedateien/FIFOs: unter Android nicht anlegbar, PRoot bindet /dev vom Host. */
    val skippedSpecial: Long = 0,
    /** Einträge, die gegen [ArchiveEntryPolicy] verstoßen haben. */
    val rejected: List<String> = emptyList(),
)

class ExtractionException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Entpackt ein `.tar.gz`-RootFS sicher in ein Verzeichnis (ADR-019).
 *
 * Sicherheitsregeln:
 * - Kein Eintrag darf außerhalb von [target] landen (Pfadnormalisierung,
 *   kein `..`, und kein Schreiben *durch* einen zuvor angelegten Symlink –
 *   absolute Symlinks wie `/etc/foo -> /usr/lib/foo` würden auf dem Host
 *   sonst ins Android-Dateisystem zeigen).
 * - setuid/setgid/sticky werden entfernt; der Eigentümer behält immer
 *   Lese-/Schreibrechte (alle Dateien gehören ohnehin der App-UID; PRoot
 *   bildet Root im Gast nach).
 * - Hardlinks werden als Kopie angelegt: `link()` ist für Apps in ihrem
 *   Datenverzeichnis durch SELinux verboten.
 * - Gerätedateien und FIFOs werden übersprungen.
 */
class RootfsExtractor {

    suspend fun extract(archive: File, target: File, onProgress: (ExtractProgress) -> Unit = {}): ExtractStats {
        val root = target.toPath().toAbsolutePath().normalize()
        Files.createDirectories(root)
        val total = archive.length()
        val counting = CountingInputStream(archive.inputStream())
        var stats = ExtractStats()
        val rejected = ArrayList<String>()
        val verifiedDirectories = HashSet<Path>().apply { add(root) }
        val directoryModes = ArrayList<Pair<Path, TarArchiveEntry>>()
        var lastReport = 0L

        TarArchiveInputStream(
            GzipCompressorInputStream.builder()
                .setInputStream(counting.buffered(BUFFER))
                .setDecompressConcatenated(true)
                .get(),
        ).use { tar ->
            while (true) {
                coroutineContext.ensureActive()
                val entry = tar.nextEntry ?: break
                stats = stats.copy(entries = stats.entries + 1)
                val relative = ArchiveEntryPolicy.sanitize(entry.name)
                if (relative == null) {
                    if (entry.name.trim('.', '/').isNotEmpty()) rejected += entry.name
                    continue
                }
                val path = root.resolve(relative).normalize()
                if (!path.startsWith(root) || path == root) {
                    rejected += entry.name
                    continue
                }
                if (!ensureParent(root, path.parent, verifiedDirectories)) {
                    rejected += entry.name
                    continue
                }
                stats = when {
                    // Vor isFile prüfen: commons-compress meldet manche Sondertypen auch als Datei.
                    entry.isFIFO || entry.isCharacterDevice || entry.isBlockDevice ->
                        stats.copy(skippedSpecial = stats.skippedSpecial + 1)
                    entry.isDirectory -> {
                        createDirectory(path)
                        verifiedDirectories.add(path)
                        directoryModes += path to entry
                        stats.copy(directories = stats.directories + 1)
                    }
                    entry.isSymbolicLink -> {
                        if (!ArchiveEntryPolicy.isSafeSymlink(relative, entry.linkName)) {
                            rejected += entry.name
                            stats
                        } else {
                            removeExisting(path)
                            Files.createSymbolicLink(path, Paths.get(entry.linkName))
                            stats.copy(symlinks = stats.symlinks + 1)
                        }
                    }
                    entry.isLink -> {
                        val source = ArchiveEntryPolicy.sanitize(entry.linkName)?.let { root.resolve(it).normalize() }
                        if (source == null || !source.startsWith(root) || !isSafeExistingFile(root, source, verifiedDirectories)) {
                            rejected += entry.name
                            stats
                        } else {
                            removeExisting(path)
                            Files.copy(source, path, StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS)
                            stats.copy(hardlinksCopied = stats.hardlinksCopied + 1)
                        }
                    }
                    entry.isFile -> {
                        removeExisting(path)
                        // CREATE_NEW + NOFOLLOW_LINKS: niemals durch einen Symlink oder in eine bestehende Datei schreiben.
                        val written = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { out -> tar.copyTo(out, BUFFER) }
                        applyMode(path, entry.mode, isDirectory = false)
                        Files.setLastModifiedTime(path, FileTime.from(entry.lastModifiedTime.toInstant()))
                        stats.copy(files = stats.files + 1, bytesWritten = stats.bytesWritten + written)
                    }
                    else -> stats.copy(skippedSpecial = stats.skippedSpecial + 1)
                }
                if (counting.count - lastReport >= REPORT_STEP) {
                    lastReport = counting.count
                    onProgress(ExtractProgress(counting.count, total, stats.entries))
                }
            }
        }
        // Verzeichnisrechte zuletzt setzen, damit schreibgeschützte Verzeichnisse
        // (z. B. 0555) während des Entpackens noch befüllt werden konnten.
        for ((dir, entry) in directoryModes.asReversed()) {
            applyMode(dir, entry.mode, isDirectory = true)
            Files.setLastModifiedTime(dir, FileTime.from(entry.lastModifiedTime.toInstant()))
        }
        onProgress(ExtractProgress(total, total, stats.entries))
        return stats.copy(rejected = rejected)
    }

    /** Legt fehlende Elternverzeichnisse an und stellt sicher, dass keines ein Symlink ist. */
    private fun ensureParent(root: Path, parent: Path, verified: MutableSet<Path>): Boolean {
        if (parent in verified) return true
        if (!parent.startsWith(root)) return false
        var current = root
        for (part in root.relativize(parent)) {
            current = current.resolve(part)
            if (current in verified) continue
            if (Files.isSymbolicLink(current)) return false
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                Files.createDirectory(current)
            } else if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                return false
            }
            verified.add(current)
        }
        return true
    }

    private fun isSafeExistingFile(root: Path, file: Path, verified: MutableSet<Path>): Boolean =
        ensureParent(root, file.parent, verified) &&
            Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)

    private fun createDirectory(path: Path) {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return
        removeExisting(path)
        try {
            Files.createDirectory(path)
        } catch (e: FileAlreadyExistsException) {
            throw ExtractionException("cannot create directory $path", e)
        }
    }

    private fun removeExisting(path: Path) {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            throw ExtractionException("archive replaces directory with non-directory: $path")
        }
        Files.deleteIfExists(path)
    }

    private fun applyMode(path: Path, mode: Int, isDirectory: Boolean) {
        val owner = if (isDirectory) 0b111_000_000 else 0b110_000_000
        Files.setPosixFilePermissions(path, toPermissions((mode and 0b111_111_111) or owner))
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        var count = 0L
            private set

        override fun read(): Int = super.read().also { if (it >= 0) count++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            super.read(b, off, len).also { if (it > 0) count += it }
        override fun skip(n: Long): Long = super.skip(n).also { count += it }
    }

    companion object {
        private const val BUFFER = 64 * 1024
        private const val REPORT_STEP = 1024L * 1024

        private val PERMISSION_BITS = listOf(
            PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE,
            PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE,
        )

        internal fun toPermissions(mode: Int): Set<PosixFilePermission> =
            PERMISSION_BITS.filterIndexedTo(HashSet()) { index, _ -> mode and (0b100_000_000 shr index) != 0 }
    }
}
