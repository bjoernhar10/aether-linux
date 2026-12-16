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
