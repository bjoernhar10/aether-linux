package org.aetherlinux.backup

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import org.aetherlinux.rootfs.FileTrees

/**
 * Tauscht ein wiederhergestelltes RootFS gegen das bestehende aus, mit
 * Rücksicherung: `rootfs → rootfs.old`, `staging → rootfs`, dann
 * `rootfs.old` löschen. Beide Umbenennungen sind atomar (gleiches
 * Dateisystem). Bricht der Prozess dazwischen ab, stellt [recover] beim
 * nächsten Start einen konsistenten Zustand her.
 */
object RootfsSwap {

    fun stagingFor(rootfs: Path): Path = rootfs.resolveSibling(rootfs.fileName.toString() + ".restore")

    fun backupFor(rootfs: Path): Path = rootfs.resolveSibling(rootfs.fileName.toString() + ".old")

    fun commit(staging: Path, rootfs: Path) {
        require(Files.isDirectory(staging, LinkOption.NOFOLLOW_LINKS)) { "staging missing" }
        val old = backupFor(rootfs)
        FileTrees.delete(old)
        val hadOld = Files.exists(rootfs, LinkOption.NOFOLLOW_LINKS)
        if (hadOld) Files.move(rootfs, old, StandardCopyOption.ATOMIC_MOVE)
        try {
            Files.move(staging, rootfs, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            if (hadOld) runCatching { Files.move(old, rootfs, StandardCopyOption.ATOMIC_MOVE) }.exceptionOrNull()?.let(e::addSuppressed)
            throw BackupException("RootFS konnte nicht ersetzt werden; bisheriger Stand bleibt erhalten", e)
        }
        // Ab hier ist die Wiederherstellung abgeschlossen; Aufräumfehler sind nicht kritisch.
        try {
            FileTrees.delete(old)
        } catch (_: java.io.IOException) {
            // wird beim nächsten recover() entfernt
        }
    }

    /**
     * Aufräumen nach einem Abbruch (z. B. App beendet während des Tauschs):
     * fehlt das RootFS, aber `rootfs.old` existiert, wird es zurückbenannt;
     * Reste von Staging und alter Kopie werden gelöscht.
     */
    fun recover(rootfs: Path): Boolean {
        val old = backupFor(rootfs)
        var restored = false
        if (!Files.exists(rootfs, LinkOption.NOFOLLOW_LINKS) && Files.isDirectory(old, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(old, rootfs, StandardCopyOption.ATOMIC_MOVE)
            restored = true
        }
        FileTrees.delete(old)
        FileTrees.delete(stagingFor(rootfs))
        return restored
    }
}
