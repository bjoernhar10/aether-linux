package org.aetherlinux.rootfs

import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermission
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Operationen auf Verzeichnisbäumen eines RootFS, die nie Symlinks folgen
 * und mit Rechten umgehen können, die der Gast gesetzt hat (z. B.
 * schreibgeschützte Verzeichnisse `0555` oder `0000`).
 */
object FileTrees {

    data class Usage(val bytes: Long, val files: Long, val directories: Long, val symlinks: Long, val other: Long)

    /** Löscht [path] rekursiv, auch mit schreibgeschützten Verzeichnissen. Folgt keinen Symlinks. */
    fun delete(path: Path) {
        val attrs = attributesOrNull(path) ?: return
        if (attrs.isDirectory) {
            ensureOwnerAccess(path)
            listChildren(path).forEach(::delete)
        }
        Files.deleteIfExists(path)
    }

    /** Scheinbare Größe (Dateilängen) und Anzahl der Einträge. */
    suspend fun usage(root: Path, onProgress: (Usage) -> Unit = {}): Usage {
        var bytes = 0L
        var files = 0L
        var dirs = 0L
        var links = 0L
        var other = 0L
        var lastReport = 0L
        suspend fun visit(path: Path) {
            coroutineContext.ensureActive()
            val attrs = attributesOrNull(path) ?: return
            when {
                attrs.isSymbolicLink -> links++
                attrs.isDirectory -> {
                    dirs++
                    try {
                        withOwnerAccess(path) { listChildren(path).forEach { visit(it) } }
                    } catch (_: IOException) {
                        // nicht lesbares Verzeichnis: Inhalt wird nicht mitgezählt
                    }
                }
                attrs.isRegularFile -> {
                    files++
                    bytes += attrs.size()
                }
                else -> other++
            }
            if (files + dirs - lastReport >= 2_000) {
                lastReport = files + dirs
                onProgress(Usage(bytes, files, dirs, links, other))
            }
        }
        visit(root)
        return Usage(bytes, files, dirs, links, other).also(onProgress)
    }

    fun attributesOrNull(path: Path): BasicFileAttributes? = try {
        Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    } catch (_: NoSuchFileException) {
        null
    }

    /** Kinder eines Verzeichnisses, nach Namen sortiert (deterministische Reihenfolge). */
    fun listChildren(dir: Path): List<Path> =
        Files.newDirectoryStream(dir).use { stream: DirectoryStream<Path> -> stream.sortedBy { it.fileName.toString() } }

    /**
     * Führt [block] mit Lese- und Durchsuchrecht des Eigentümers (`u+rx`) auf
     * [dir] aus. Fehlen sie, werden sie für die gesamte Dauer von [block]
     * gesetzt – also auch während des Abstiegs in Unterverzeichnisse, denn
     * ohne `x` auf [dir] sind auch dessen Kinder nicht erreichbar – und
     * danach zurückgenommen. Ohne Wirkung, wenn die Rechte schon da sind.
     */
    inline fun <T> withOwnerAccess(dir: Path, block: () -> T): T {
        val original = Files.getPosixFilePermissions(dir, LinkOption.NOFOLLOW_LINKS)
        if (original.contains(PosixFilePermission.OWNER_READ) && original.contains(PosixFilePermission.OWNER_EXECUTE)) {
            return block()
        }
        Files.setPosixFilePermissions(dir, original + PosixFilePermission.OWNER_READ + PosixFilePermission.OWNER_EXECUTE)
        try {
            return block()
        } finally {
            Files.setPosixFilePermissions(dir, original)
        }
    }

    /**
     * Führt [block] aus; scheitert er an fehlenden Rechten des Eigentümers,
     * wird `u+r` vorübergehend gesetzt und danach zurückgenommen.
     */
    fun <T> withReadableFile(file: Path, block: () -> T): T = try {
        block()
    } catch (_: AccessDeniedException) {
        withTemporaryPermissions(file, setOf(PosixFilePermission.OWNER_READ), block)
    }

    private fun <T> withTemporaryPermissions(path: Path, extra: Set<PosixFilePermission>, block: () -> T): T {
        val original = Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
        Files.setPosixFilePermissions(path, original + extra)
        try {
            return block()
        } finally {
            Files.setPosixFilePermissions(path, original)
        }
    }

    private fun ensureOwnerAccess(dir: Path) {
        val perms = try {
            Files.getPosixFilePermissions(dir, LinkOption.NOFOLLOW_LINKS)
        } catch (_: IOException) {
            return
        }
        val needed = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)
        if (!perms.containsAll(needed)) Files.setPosixFilePermissions(dir, perms + needed)
    }
}
