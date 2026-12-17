package org.aetherlinux.backup

import java.security.MessageDigest

/**
 * Kanonische Prüfsumme einer Sicherung. Für jeden RootFS-Eintrag gehen Typ,
 * Pfad, Rechte, Änderungszeit (Sekunden), Größe, Symlink-Ziel und Inhalt
 * ein – Writer und Reader berechnen sie identisch, unabhängig von der
 * Tar-Kodierung. Erkennt Beschädigung und Kürzung; gegen absichtliche
 * Manipulation schützt sie nicht (siehe ADR-035).
 */
internal class IntegrityHasher {
    private val digest = MessageDigest.getInstance(BackupIntegrity.ALGORITHM)
    var entries = 0L
        private set
    var contentBytes = 0L
        private set

    fun manifest(bytes: ByteArray) {
        digest.update("aether-backup-manifest\u0000".toByteArray(Charsets.UTF_8))
        digest.update(bytes)
    }

    fun entry(type: Char, path: String, mode: Int, mtimeSeconds: Long, size: Long, linkTarget: String) {
        entries++
        val header = "$type\u0000$path\u0000${(mode and 0xFFF).toString(8)}\u0000$mtimeSeconds\u0000$size\u0000$linkTarget\u0000"
        digest.update(header.toByteArray(Charsets.UTF_8))
    }

    fun content(buffer: ByteArray, offset: Int, length: Int) {
        contentBytes += length
        digest.update(buffer, offset, length)
    }

    fun hex(): String = digest.digest().joinToString("") { "%02x".format(it) }

    companion object {
        const val DIRECTORY = 'd'
        const val FILE = 'f'
        const val SYMLINK = 'l'
    }
}
