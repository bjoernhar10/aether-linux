package org.aetherlinux.rootfs

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFileAttributes
import java.nio.file.attribute.PosixFilePermission
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Dateiverwaltung für das Dateisystem einer Instanz, vom Host aus (ADR-037).
 *
 * Alle Pfade sind **Gastpfade** (`/home/aether`). Verzeichnisse werden nur
 * über ihren kanonischen Gastpfad angesprochen (ohne Symlinks unterwegs); ein
 * Symlink wird wie im Gast aufgelöst ([GuestFiles.resolveFollowingLinks]),
 * absolute Ziele also relativ zur RootFS-Wurzel – nie ins Android-Dateisystem.
 * Operationen auf dem letzten Pfadelement folgen keinen Symlinks: Löschen
 * eines Symlinks löscht den Link, nicht sein Ziel.
 *
 * Eigentümer und Gruppe zeigt PRoot im Gast virtuell an; auf dem Host gehören
 * alle Dateien der App-UID. Neue Dateien erhalten deshalb nur Rechte, keine
 * Eigentümer – wie bei Dateien, die ein Gastprozess anlegt.
 */
class GuestFileSystem(rootDirectory: File) {
    private val files = GuestFiles(rootDirectory)
    val root: Path get() = files.root

    enum class Type { DIRECTORY, FILE, SYMLINK, OTHER }

    data class Entry(
        val name: String,
        /** Gastpfad dieses Eintrags (bei Symlinks der Pfad des Links). */
        val path: String,
        val type: Type,
        val sizeBytes: Long,
        val modifiedMillis: Long,
        /** Rechte-Bits (0..0o7777). */
        val mode: Int,
        /** Ziel eines Symlinks, wie gespeichert. */
        val linkTarget: String? = null,
        /** Typ des aufgelösten Ziels (null: hängender Link oder Schleife). */
        val targetType: Type? = null,
    ) {
        val isHidden: Boolean get() = name.startsWith(".")
        /** Öffnet sich als Verzeichnis (auch über einen Symlink). */
        val isDirectoryLike: Boolean get() = type == Type.DIRECTORY || targetType == Type.DIRECTORY
        val permissions: String get() = permissionString(type, mode)
    }

    /** Textvorschau einer Datei. */
    data class TextPreview(val text: String, val truncated: Boolean, val binary: Boolean, val sizeBytes: Long)

    class NotADirectoryException(path: String) : IOException("Kein Verzeichnis: $path")
    class InvalidNameException(message: String) : IOException(message)

    /** Normalisiert einen Gastpfad (absolut, ohne `.`/`..`/doppelte `/`). */
    fun normalize(path: String): String {
        val parts = ArrayList<String>()
        for (p in path.split('/')) {
            when (p) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += p
            }
        }
        return "/" + parts.joinToString("/")
    }

    fun parent(path: String): String? = normalize(path).takeIf { it != "/" }?.substringBeforeLast('/')?.ifEmpty { "/" }

    fun child(dir: String, name: String): String = normalize("$dir/$name")

    /** Brotkrumen: `/home/aether` → `/`, `/home`, `/home/aether`. */
    fun breadcrumbs(path: String): List<Pair<String, String>> {
        val normalized = normalize(path)
        if (normalized == "/") return listOf("/" to "/")
        val parts = normalized.removePrefix("/").split('/')
        return listOf("/" to "/") + parts.indices.map { i -> parts[i] to "/" + parts.subList(0, i + 1).joinToString("/") }
    }

    /**
     * Kanonischer Gastpfad eines Verzeichnisses (Symlinks aufgelöst).
     * @throws NotADirectoryException wenn das Ziel kein Verzeichnis ist.
     */
    fun canonicalDirectory(path: String): String {
        val host = files.resolveFollowingLinks(normalize(path)) ?: throw IOException("Symlink-Schleife: $path")
        if (!Files.isDirectory(host, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.exists(host, LinkOption.NOFOLLOW_LINKS)) throw NoSuchFileException(path)
            throw NotADirectoryException(path)
        }
        return guestPathOf(host)
    }

    /** Einträge eines Verzeichnisses: Verzeichnisse zuerst, dann nach Name (ohne Groß-/Kleinschreibung). */
    suspend fun list(directory: String, showHidden: Boolean = false): List<Entry> {
        val dir = canonicalDirectory(directory)
        val host = hostPath(dir)
        val children = FileTrees.withOwnerAccess(host) { FileTrees.listChildren(host) }
        val result = ArrayList<Entry>(children.size)
        for (child in children) {
            coroutineContext.ensureActive()
            val name = child.fileName.toString()
            if (!showHidden && name.startsWith(".")) continue
            entryOrNull(child(dir, name), child)?.let(result::add)
        }
        return result.sortedWith(compareBy<Entry>({ !it.isDirectoryLike }, { it.name.lowercase() }, { it.name }))
    }

    /** Angaben zu einem Eintrag (folgt einem Symlink am Ende nicht). */
    fun stat(path: String): Entry {
        val normalized = normalize(path)
        return entryOrNull(normalized, hostPath(normalized)) ?: throw NoSuchFileException(normalized)
    }

    fun createDirectory(parent: String, name: String): Entry {
        checkName(name)
        val dir = canonicalDirectory(parent)
        val target = hostPath(child(dir, name))
        try {
            Files.createDirectory(target)
        } catch (e: FileAlreadyExistsException) {
            throw IOException("„$name“ existiert bereits")
        }
        return stat(child(dir, name))
    }

    /** Benennt einen Eintrag im selben Verzeichnis um; überschreibt nichts. */
    fun rename(path: String, newName: String): Entry {
        checkName(newName)
        val normalized = normalize(path)
        val parent = canonicalDirectory(parent(normalized) ?: throw IOException("Die Wurzel kann nicht umbenannt werden"))
        val source = hostPath(child(parent, normalized.substringAfterLast('/')))
        val target = hostPath(child(parent, newName))
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw IOException("„$newName“ existiert bereits")
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
        return stat(child(parent, newName))
    }

    /** Löscht einen Eintrag samt Inhalt; ein Symlink wird als Link gelöscht. */
    suspend fun delete(path: String) {
        val normalized = normalize(path)
        if (normalized == "/") throw IOException("Die Wurzel kann nicht gelöscht werden")
        val parent = canonicalDirectory(parent(normalized)!!)
        val host = hostPath(child(parent, normalized.substringAfterLast('/')))
        if (!Files.exists(host, LinkOption.NOFOLLOW_LINKS)) throw NoSuchFileException(normalized)
        coroutineContext.ensureActive()
        FileTrees.delete(host)
    }

    /** Liest höchstens [maxBytes] als UTF-8-Text; erkennt Binärdaten. Folgt Symlinks wie der Gast. */
    fun readText(path: String, maxBytes: Int = 256 * 1024): TextPreview {
        val host = files.resolveFollowingLinks(normalize(path)) ?: throw IOException("Symlink-Schleife: $path")
        if (!Files.isRegularFile(host, LinkOption.NOFOLLOW_LINKS)) throw IOException("Keine reguläre Datei: $path")
        val size = Files.size(host)
        val bytes = FileTrees.withReadableFile(host) {
            Files.newInputStream(host, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(maxBytes) }
        }
        val truncated = size > bytes.size
        if (bytes.any { it == 0.toByte() }) return TextPreview("", truncated, binary = true, sizeBytes = size)
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(if (truncated) CodingErrorAction.REPLACE else CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            TextPreview(decoder.decode(ByteBuffer.wrap(bytes)).toString(), truncated, binary = false, sizeBytes = size)
        } catch (_: CharacterCodingException) {
            TextPreview("", truncated, binary = true, sizeBytes = size)
        }
    }

    /** Öffnet eine Datei zum Lesen (Export); folgt Symlinks wie der Gast. */
    fun openRead(path: String): InputStream {
        val host = files.resolveFollowingLinks(normalize(path)) ?: throw IOException("Symlink-Schleife: $path")
        if (!Files.isRegularFile(host, LinkOption.NOFOLLOW_LINKS)) throw IOException("Keine reguläre Datei: $path")
        return Files.newInputStream(host, LinkOption.NOFOLLOW_LINKS)
    }

    /**
     * Schreibt eine neue Datei (Import). Erst in eine versteckte Teildatei,
     * dann atomar umbenannt; eine bestehende Datei wird nicht überschrieben.
     * @return der Eintrag; bei Abbruch oder Fehler bleibt nichts zurück.
     */
    suspend fun importFile(parent: String, name: String, input: InputStream, onProgress: (Long) -> Unit = {}): Entry {
        checkName(name)
        val dir = canonicalDirectory(parent)
        val target = hostPath(child(dir, name))
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw IOException("„$name“ existiert bereits")
        val partial = hostPath(child(dir, ".$name.aether-partial"))
        try {
            Files.newOutputStream(partial, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { out ->
                val buffer = ByteArray(BUFFER)
                var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    total += n
                    onProgress(total)
                }
            }
            Files.setPosixFilePermissions(partial, DEFAULT_FILE_PERMISSIONS)
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw IOException("„$name“ existiert bereits")
            Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(partial)
        }
        return stat(child(dir, name))
    }

    /** Freier Name nach dem Muster „name (2).ext“. */
    fun uniqueName(parent: String, name: String): String {
        val dir = canonicalDirectory(parent)
        if (!Files.exists(hostPath(child(dir, name)), LinkOption.NOFOLLOW_LINKS)) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        val ext = name.substring(dot)
        var i = 2
        while (true) {
            val candidate = "$base ($i)$ext"
            if (!Files.exists(hostPath(child(dir, candidate)), LinkOption.NOFOLLOW_LINKS)) return candidate
            i++
        }
    }

    /** Ändert die Rechte-Bits (wie `chmod`, ohne Symlinks zu folgen). */
    fun chmod(path: String, mode: Int) {
        val normalized = normalize(path)
        val parent = canonicalDirectory(parent(normalized) ?: "/")
        val host = if (normalized == "/") root else hostPath(child(parent, normalized.substringAfterLast('/')))
        if (Files.isSymbolicLink(host)) throw IOException("Rechte eines Symlinks sind nicht änderbar")
        Files.setPosixFilePermissions(host, permissionsOf(mode))
    }

    /** Host-Pfad eines kanonischen Gastpfads; Elternteile dürfen keine Symlinks sein. */
    private fun hostPath(guestPath: String): Path = if (normalize(guestPath) == "/") root else files.resolve(normalize(guestPath))

    private fun guestPathOf(host: Path): String {
        val rel = root.relativize(host).toString()
        return if (rel.isEmpty()) "/" else "/$rel"
    }

    private fun entryOrNull(guestPath: String, host: Path): Entry? {
        val attrs = try {
            Files.readAttributes(host, PosixFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return null
        }
        val type = when {
            attrs.isSymbolicLink -> Type.SYMLINK
            attrs.isDirectory -> Type.DIRECTORY
            attrs.isRegularFile -> Type.FILE
            else -> Type.OTHER
        }
        val mode = modeOf(attrs.permissions())
        val name = if (guestPath == "/") "/" else guestPath.substringAfterLast('/')
        if (type != Type.SYMLINK) {
            return Entry(name, guestPath, type, if (type == Type.FILE) attrs.size() else 0, attrs.lastModifiedTime().toMillis(), mode)
        }
        val target = runCatching { Files.readSymbolicLink(host).toString() }.getOrNull()
        val resolved = files.resolveFollowingLinks(guestPath)
        val targetType = resolved?.let { r ->
            when {
                Files.isDirectory(r, LinkOption.NOFOLLOW_LINKS) -> Type.DIRECTORY
                Files.isRegularFile(r, LinkOption.NOFOLLOW_LINKS) -> Type.FILE
                Files.exists(r, LinkOption.NOFOLLOW_LINKS) -> Type.OTHER
                else -> null
            }
        }
        val size = if (targetType == Type.FILE) runCatching { Files.size(resolved) }.getOrDefault(0) else 0
        return Entry(name, guestPath, type, size, attrs.lastModifiedTime().toMillis(), 0b111_111_111, target, targetType)
    }

    private fun checkName(name: String) {
        when {
            name.isEmpty() -> throw InvalidNameException("Der Name darf nicht leer sein")
            name == "." || name == ".." -> throw InvalidNameException("„$name“ ist als Name nicht erlaubt")
            '/' in name -> throw InvalidNameException("Der Name darf kein „/“ enthalten")
            name.any { it == '\u0000' || it.isISOControl() } -> throw InvalidNameException("Der Name enthält Steuerzeichen")
            name.toByteArray(Charsets.UTF_8).size > 255 -> throw InvalidNameException("Der Name ist zu lang (max. 255 Byte)")
        }
    }

    companion object {
        private const val BUFFER = 64 * 1024
        private val ORDER = PosixFilePermission.entries.toTypedArray() // OWNER_READ … OTHERS_EXECUTE
        private val DEFAULT_FILE_PERMISSIONS = permissionsOf(0b110_100_100)

        fun modeOf(perms: Set<PosixFilePermission>): Int =
            ORDER.foldIndexed(0) { i, acc, p -> if (p in perms) acc or (0b100_000_000 shr i) else acc }

        fun permissionsOf(mode: Int): Set<PosixFilePermission> =
            ORDER.filterIndexed { i, _ -> mode and (0b100_000_000 shr i) != 0 }.toSet()

        /** `drwxr-xr-x`-Darstellung. */
        fun permissionString(type: Type, mode: Int): String {
            val prefix = when (type) {
                Type.DIRECTORY -> 'd'
                Type.SYMLINK -> 'l'
                Type.FILE -> '-'
                Type.OTHER -> '?'
            }
            val chars = "rwxrwxrwx"
            return prefix + chars.mapIndexed { i, c -> if (mode and (0b100_000_000 shr i) != 0) c else '-' }.joinToString("")
        }

        /** Oktal-Darstellung (`755`). */
        fun octal(mode: Int): String = Integer.toOctalString(mode and 0b111_111_111).padStart(3, '0')
    }
}
