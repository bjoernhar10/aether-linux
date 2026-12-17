package org.aetherlinux.rootfs

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Schreibt und liest Dateien eines RootFS *vom Host aus*, ohne Symlinks zu
 * folgen. Im RootFS zeigen absolute Symlinks auf Gastpfade (z. B.
 * `/etc/resolv.conf -> /run/systemd/...`); auf dem Host würden sie ins
 * Android-Dateisystem zeigen.
 */
class GuestFiles(rootDirectory: File) {
    val root: Path = rootDirectory.toPath().toAbsolutePath().normalize()

    /** Host-Pfad zu einem Gastpfad; wirft, wenn ein Elternteil ein Symlink ist. */
    fun resolve(guestPath: String): Path {
        val relative = ArchiveEntryPolicy.sanitize(guestPath) ?: throw IOException("invalid guest path: $guestPath")
        val path = root.resolve(relative).normalize()
        if (!path.startsWith(root)) throw IOException("guest path escapes rootfs: $guestPath")
        var current = root
        for (part in root.relativize(path.parent)) {
            current = current.resolve(part)
            if (Files.isSymbolicLink(current)) throw IOException("symlink in guest path: $current")
        }
        return path
    }

    /**
     * Löst [guestPath] wie der Gast auf: Symlinks werden verfolgt, absolute
     * Ziele beziehen sich auf das RootFS, `..` endet an dessen Wurzel (wie
     * chroot). Das Ergebnis liegt immer innerhalb von [root]; `null` bei
     * Symlink-Schleifen.
     */
    fun resolveFollowingLinks(guestPath: String, maxLinks: Int = 40): Path? {
        val pending = ArrayDeque(components(guestPath))
        val resolved = ArrayList<String>()
        var links = 0
        while (pending.isNotEmpty()) {
            when (val part = pending.removeFirst()) {
                "", "." -> Unit
                ".." -> if (resolved.isNotEmpty()) resolved.removeAt(resolved.lastIndex)
                else -> {
                    resolved += part
                    val host = root.resolve(resolved.joinToString("/"))
                    if (Files.isSymbolicLink(host)) {
                        if (++links > maxLinks) return null
                        val target = Files.readSymbolicLink(host).toString()
                        resolved.removeAt(resolved.lastIndex)
                        if (target.startsWith("/")) resolved.clear()
                        components(target).asReversed().forEach(pending::addFirst)
                    }
                }
            }
        }
        return if (resolved.isEmpty()) root else root.resolve(resolved.joinToString("/"))
    }

    /** Wie [readText], folgt aber Symlinks im Gast (z. B. `/etc/os-release`). */
    fun readTextFollowingLinks(guestPath: String): String? {
        val path = resolveFollowingLinks(guestPath) ?: return null
        return if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) String(Files.readAllBytes(path), Charsets.UTF_8) else null
    }

    private fun components(path: String): List<String> = path.split('/')

    fun exists(guestPath: String): Boolean = Files.exists(resolve(guestPath), LinkOption.NOFOLLOW_LINKS)

    /** Liest eine reguläre Datei (kein Symlink) oder liefert `null`. */
    fun readText(guestPath: String): String? {
        val path = resolve(guestPath)
        return if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) String(Files.readAllBytes(path), Charsets.UTF_8) else null
    }

    /** Ersetzt [guestPath] atomar durch eine reguläre Datei (ein vorhandener Symlink wird ersetzt, nicht verfolgt). */
    fun writeText(guestPath: String, content: String, mode: Int = 0b110_100_100) {
        val path = resolve(guestPath)
        Files.createDirectories(path.parent)
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw IOException("is a directory: $guestPath")
        val tmp = path.resolveSibling(".${path.fileName}.aether-tmp")
        Files.deleteIfExists(tmp)
        Files.write(tmp, content.toByteArray(Charsets.UTF_8))
        Files.setPosixFilePermissions(tmp, RootfsExtractor.toPermissions(mode))
        Files.deleteIfExists(path)
        Files.move(tmp, path, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    fun createDirectories(guestPath: String): Path {
        val path = resolve(guestPath)
        if (Files.isSymbolicLink(path)) throw IOException("symlink in guest path: $path")
        return Files.createDirectories(path)
    }
}
