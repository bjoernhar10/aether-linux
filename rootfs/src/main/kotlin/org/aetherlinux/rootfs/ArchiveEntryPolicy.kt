package org.aetherlinux.rootfs

/**
 * Sicherheitsregeln für Einträge aus RootFS-Archiven. Ein manipuliertes
 * Archiv darf niemals außerhalb des Zielverzeichnisses schreiben
 * („Zip Slip“ / Path Traversal).
 */
object ArchiveEntryPolicy {

    /**
     * Normalisiert einen Archivpfad zu einem relativen Pfad innerhalb des
     * RootFS oder liefert `null`, wenn der Eintrag verworfen werden muss.
     */
    fun sanitize(entryName: String): String? {
        if (entryName.isEmpty() || '\u0000' in entryName) return null
        val parts = ArrayList<String>()
        // Nur '/' trennt (tar, Linux); '\\' ist ein gewöhnliches Namenszeichen (z. B. systemd-Units „…\\x2d…“).
        for (part in entryName.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> return null // kein Hinaufsteigen erlaubt, auch nicht „harmlos“
                else -> parts += part
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString("/")
    }

    /**
     * Prüft ein Symlink-Ziel. Absolute Ziele sind im RootFS normal (sie werden
     * unter PRoot relativ zum RootFS aufgelöst); relative Ziele dürfen das
     * RootFS nicht verlassen.
     */
    fun isSafeSymlink(entryPath: String, target: String): Boolean {
        if (target.isEmpty() || '\u0000' in target) return false
        if (target.startsWith("/")) return true
        val depth = entryPath.split('/').size - 1
        var level = depth
        for (part in target.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (--level < 0) return false
                else -> level++
            }
        }
        return true
    }
}
