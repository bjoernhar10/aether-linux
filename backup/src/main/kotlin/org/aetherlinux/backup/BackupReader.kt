package org.aetherlinux.backup

import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileTime
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import org.aetherlinux.rootfs.ArchiveEntryPolicy
import org.aetherlinux.rootfs.FileTrees
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream

/**
 * Liest, prüft und entpackt Sicherungen (ADR-035).
 *
 * - [readManifest] liest nur die Kopfdatei (Vorschau beim Import).
 * - [verify] liest das gesamte Archiv und prüft die Integrität, ohne zu schreiben.
 * - [restore] entpackt in ein **neues, leeres** Zielverzeichnis (Staging).
 *   Schlägt irgendetwas fehl – auch die Prüfsumme am Ende –, wird das Ziel
 *   wieder gelöscht. Erst der Aufrufer tauscht ein erfolgreich
 *   wiederhergestelltes Staging-Verzeichnis gegen das RootFS aus
 *   ([RootfsSwap]); die bestehende Instanz bleibt bis dahin unberührt.
 *
 * Sicherheitsregeln wie bei der Installation (ADR-019): keine Pfade
 * außerhalb des Ziels, keine Symlink-Elternverzeichnisse, keine
 * Gerätedateien, keine setuid-Bits auf dem Host.
 */
class BackupReader {

    data class Result(
        val manifest: BackupManifest,
        val integrity: BackupIntegrity,
        /** Symlinks mit relativem Ziel außerhalb des RootFS (verworfen, wie bei der Installation). */
        val rejectedSymlinks: List<String>,
        /** Sonderbits (setuid/setgid/sticky), die auf dem Android-Dateisystem nicht gesetzt werden können. */
        val droppedSpecialBits: Long,
    )

    suspend fun readManifest(input: InputStream): BackupManifest = openTar(input).use { (tar, _) ->
        readManifestEntry(tar).first
    }

    suspend fun verify(input: InputStream, onProgress: (BackupProgress) -> Unit = {}): Result =
        process(input, target = null, freeSpace = null, onProgress)

    /**
     * Entpackt nach [target] (darf nicht existieren). [freeSpace] liefert den
     * verfügbaren Speicher am Ziel; geprüft wird nach dem Lesen des Manifests.
     */
    suspend fun restore(
        input: InputStream,
        target: Path,
        freeSpace: () -> Long = { target.toAbsolutePath().parent.toFile().usableSpace },
        onProgress: (BackupProgress) -> Unit = {},
    ): Result {
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw BackupException("Zielverzeichnis existiert bereits: $target")
        try {
            return process(input, target, freeSpace, onProgress)
        } catch (e: Throwable) {
            runCatching { FileTrees.delete(target) }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        }
    }

    private suspend fun process(
        input: InputStream,
        target: Path?,
        freeSpace: (() -> Long)?,
        onProgress: (BackupProgress) -> Unit,
    ): Result = openTar(input).use { (tar, gzip) ->
        val phase = if (target == null) BackupProgress.Phase.VERIFYING else BackupProgress.Phase.READING
        val (manifest, manifestBytes) = readManifestEntry(tar)
        if (target != null && freeSpace != null) {
            val required = manifest.contentBytes + manifest.entries * ENTRY_OVERHEAD + SPACE_MARGIN
            val available = freeSpace()
            if (available in 0 until required) throw InsufficientSpaceException(required, available)
        }
        val root = target?.toAbsolutePath()?.normalize()
        root?.let { Files.createDirectories(it) }

        val hasher = IntegrityHasher()
        hasher.manifest(manifestBytes)
        val buffer = ByteArray(BackupWriter.BUFFER)
        val directories = ArrayList<Triple<Path, Int, Long>>()
        val verifiedDirs = HashSet<Path>().apply { root?.let(::add) }
        val rejected = ArrayList<String>()
        var droppedBits = 0L
        var lastReport = 0L
        var seenRoot = false
        fun report() = onProgress(BackupProgress(phase, hasher.contentBytes, manifest.contentBytes, hasher.entries, manifest.entries))

        report()
        var integrity: BackupIntegrity? = null
        while (integrity == null) {
            coroutineContext.ensureActive()
            val entry = tar.nextEntry ?: throw IntegrityException("Sicherung ist unvollständig (Prüfeintrag fehlt – abgebrochen oder abgeschnitten?)")
            if (entry.name == BackupFormat.INTEGRITY) {
                integrity = parse(BackupIntegrity.serializer(), readSmall(tar, entry), "Prüfeintrag")
                continue
            }
            if (!entry.name.startsWith(BackupFormat.ROOTFS)) throw IntegrityException("Unerwarteter Eintrag: ${entry.name.take(200)}")
            // Das Manifest ist die Obergrenze: Ein manipuliertes Archiv darf nicht mehr
            // Einträge oder Daten schreiben, als für die Speicherplatzprüfung angegeben wurde.
            if (hasher.entries >= manifest.entries) throw IntegrityException("Mehr Einträge als im Manifest angegeben")
            if (entry.size > manifest.contentBytes - hasher.contentBytes) throw IntegrityException("Mehr Daten als im Manifest angegeben")
            val relative = if (entry.name.trimEnd('/') + "/" == BackupFormat.ROOTFS) {
                ""
            } else {
                ArchiveEntryPolicy.sanitize(entry.name.removePrefix(BackupFormat.ROOTFS))
                    ?: throw IntegrityException("Unzulässiger Pfad im Archiv: ${entry.name.take(200)}")
            }
            if (relative.isEmpty()) {
                if (seenRoot || !entry.isDirectory) throw IntegrityException("Ungültiger Wurzeleintrag")
                seenRoot = true
            } else if (!seenRoot) {
                throw IntegrityException("Wurzeleintrag fehlt")
            }
            val mode = entry.mode and 0xFFF
            val mtime = entry.lastModifiedTime.toInstant().epochSecond
            val path = root?.let { if (relative.isEmpty()) it else it.resolve(relative).normalize() }
            if (path != null && !path.startsWith(root)) throw IntegrityException("Unzulässiger Pfad im Archiv: ${entry.name.take(200)}")
            if (path != null && relative.isNotEmpty()) {
                if (!ensureParent(root, path.parent, verifiedDirs)) throw IntegrityException("Pfad führt durch einen Symlink: /$relative")
                if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw IntegrityException("Doppelter Eintrag: /$relative")
            }
            if (mode and SPECIAL_BITS != 0 && (entry.isFile || entry.isDirectory)) droppedBits++

            when {
                entry.isDirectory -> {
                    hasher.entry(IntegrityHasher.DIRECTORY, relative, mode, mtime, 0, "")
                    if (path != null) {
                        if (relative.isNotEmpty()) Files.createDirectory(path)
                        verifiedDirs.add(path)
                        directories += Triple(path, mode, mtime)
                    }
                }
                entry.isSymbolicLink -> {
                    val link = entry.linkName
                    if (link.isEmpty() || '\u0000' in link) throw IntegrityException("Ungültiges Symlink-Ziel: /$relative")
                    hasher.entry(IntegrityHasher.SYMLINK, relative, mode, mtime, 0, link)
                    if (path != null) {
                        if (ArchiveEntryPolicy.isSafeSymlink(relative, link)) {
                            Files.createSymbolicLink(path, Paths.get(link))
                        } else {
                            rejected += "/$relative -> $link"
                        }
                    }
                }
                isRegularFile(entry) -> {
                    hasher.entry(IntegrityHasher.FILE, relative, mode, mtime, entry.size, "")
                    val out = path?.let {
                        try {
                            Files.newOutputStream(it, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
                        } catch (e: FileAlreadyExistsException) {
                            throw IntegrityException("Doppelter Eintrag: /$relative")
                        }
                    }
                    var copied = 0L
                    out.use { stream ->
                        while (true) {
                            val n = tar.read(buffer)
                            if (n < 0) break
                            if (copied + n > entry.size) throw IntegrityException("Datei größer als angegeben: /$relative")
                            stream?.write(buffer, 0, n)
                            hasher.content(buffer, 0, n)
                            copied += n
                            if (hasher.contentBytes - lastReport >= BackupWriter.REPORT_STEP) {
                                lastReport = hasher.contentBytes
                                report()
                            }
                        }
                    }
                    if (copied != entry.size) throw IntegrityException("Datei unvollständig: /$relative")
                    if (path != null) {
                        // Zeit vor den Rechten: Java öffnet die Datei zum Setzen der
                        // Zeit, was ohne root bei Modus 0000 scheitern würde.
                        Files.setLastModifiedTime(path, FileTime.from(entry.lastModifiedTime.toInstant()))
                        Files.setPosixFilePermissions(path, BackupWriter.toPermissions(mode))
                    }
                }
                else -> throw IntegrityException("Nicht unterstützter Eintragstyp in /$relative")
            }
            if (hasher.entries % 2_000 == 0L) report()
        }

        // Nach dem Prüfeintrag darf nichts mehr folgen; der gzip-Strom wird bis
        // zum Ende gelesen, damit CRC32 und Länge des gzip-Trailers geprüft werden.
        if (tar.nextEntry != null) throw IntegrityException("Daten nach dem Prüfeintrag")
        try {
            while (gzip.read(buffer) >= 0) coroutineContext.ensureActive()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw IntegrityException("Komprimierte Daten beschädigt: ${e.message}")
        }

        val computed = hasher.hex()
        if (integrity.algorithm != BackupIntegrity.ALGORITHM) throw UnsupportedBackupException("Unbekanntes Prüfverfahren: ${integrity.algorithm}")
        if (!computed.equals(integrity.digest, ignoreCase = true)) throw IntegrityException("Prüfsumme stimmt nicht – Sicherung ist beschädigt")
        if (hasher.entries != integrity.entries || hasher.entries != manifest.entries ||
            hasher.contentBytes != integrity.contentBytes || hasher.contentBytes != manifest.contentBytes
        ) throw IntegrityException("Anzahl der Einträge oder Datenmenge stimmt nicht mit dem Manifest überein")

        // Verzeichnisrechte und -zeiten zuletzt (tiefste zuerst), damit
        // schreibgeschützte Verzeichnisse vorher befüllt werden konnten.
        if (target != null) {
            onProgress(BackupProgress(BackupProgress.Phase.READING, manifest.contentBytes, manifest.contentBytes, manifest.entries, manifest.entries))
            for ((dir, mode, mtime) in directories.asReversed()) {
                Files.setLastModifiedTime(dir, FileTime.from(mtime, java.util.concurrent.TimeUnit.SECONDS))
                Files.setPosixFilePermissions(dir, BackupWriter.toPermissions(mode))
            }
        }
        report()
        Result(manifest, integrity, rejected, droppedBits)
    }

    private fun isRegularFile(entry: TarArchiveEntry): Boolean =
        entry.isFile && !entry.isLink && !entry.isSymbolicLink && !entry.isCharacterDevice &&
            !entry.isBlockDevice && !entry.isFIFO && !entry.isDirectory

    private fun readManifestEntry(tar: TarArchiveInputStream): Pair<BackupManifest, ByteArray> {
        val first = try {
            tar.nextEntry
        } catch (e: IOException) {
            throw UnsupportedBackupException("Keine Aether-Linux-Sicherung (kein gültiges tar.gz): ${e.message}")
        }
        if (first == null || first.name != BackupFormat.MANIFEST) throw UnsupportedBackupException("Keine Aether-Linux-Sicherung (Manifest fehlt)")
        val bytes = readSmall(tar, first)
        val manifest = parse(BackupManifest.serializer(), bytes, "Manifest")
        if (manifest.format != BackupManifest.FORMAT) throw UnsupportedBackupException("Unbekanntes Format: ${manifest.format.take(50)}")
        if (manifest.formatVersion > BackupManifest.FORMAT_VERSION) {
            throw UnsupportedBackupException("Sicherung stammt aus einer neueren App-Version (Format ${manifest.formatVersion})")
        }
        if (manifest.entries < 1 || manifest.contentBytes < 0) throw IntegrityException("Manifest ist ungültig")
        return manifest to bytes
    }

    private fun readSmall(tar: TarArchiveInputStream, entry: TarArchiveEntry): ByteArray {
        if (!isRegularFile(entry) || entry.size > BackupFormat.MAX_METADATA_BYTES) throw IntegrityException("Ungültiger Metadateneintrag: ${entry.name}")
        val bytes = tar.readNBytes(entry.size.toInt())
        if (bytes.size.toLong() != entry.size) throw IntegrityException("Metadaten unvollständig")
        return bytes
    }

    private fun <T> parse(serializer: kotlinx.serialization.KSerializer<T>, bytes: ByteArray, what: String): T = try {
        BackupFormat.json.decodeFromString(serializer, bytes.toString(Charsets.UTF_8))
    } catch (e: SerializationException) {
        throw IntegrityException("$what ist beschädigt: ${e.message?.take(200)}")
    } catch (e: IllegalArgumentException) {
        throw IntegrityException("$what enthält ungültige Werte: ${e.message?.take(200)}")
    }

    /** Wie beim Entpacken der Installation: Eltern anlegen, nie durch Symlinks. */
    private fun ensureParent(root: Path, parent: Path, verified: MutableSet<Path>): Boolean {
        if (parent in verified) return true
        if (!parent.startsWith(root)) return false
        var current = root
        for (part in root.relativize(parent)) {
            current = current.resolve(part)
            if (current in verified) continue
            if (Files.isSymbolicLink(current)) return false
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) return false // Format: Verzeichnis kommt vor Inhalt
            if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) return false
            verified.add(current)
        }
        return true
    }

    private class OpenTar(val tar: TarArchiveInputStream, val gzip: InputStream) : AutoCloseable {
        operator fun component1() = tar
        operator fun component2() = gzip
        override fun close() = tar.close()
    }

    private fun openTar(input: InputStream): OpenTar {
        val gzip = try {
            GzipCompressorInputStream.builder().setInputStream(input.buffered(BackupWriter.BUFFER)).get()
        } catch (e: IOException) {
            throw UnsupportedBackupException("Keine Aether-Linux-Sicherung (kein gzip): ${e.message}")
        }
        return OpenTar(TarArchiveInputStream(gzip, BackupWriter.BUFFER), gzip)
    }

    private companion object {
        /** Zuschlag für Verzeichniseinträge/Blöcke je Eintrag und Sicherheitsreserve. */
        const val ENTRY_OVERHEAD = 4096L
        const val SPACE_MARGIN = 64L * 1024 * 1024
        const val SPECIAL_BITS = 0xE00
    }
}
