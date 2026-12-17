package org.aetherlinux.engine.desktop.vnc

import java.security.SecureRandom
import org.bouncycastle.crypto.engines.DESEngine
import org.bouncycastle.crypto.params.KeyParameter

/**
 * VNC-Authentifizierung (RFB 6.2.2) und das Passwortdatei-Format von
 * TigerVNC (`vncpasswd -f`). Beides nutzt DES mit bitgespiegelten
 * Schlüsselbytes – ein Protokollrelikt, kein Schutz gegen einen Angreifer,
 * der den Verkehr mitliest. Aether nutzt es nur zusätzlich zur eigentlichen
 * Absicherung (Unix-Socket mit Modus 0600 im privaten App-Speicher, ADR-030).
 */
object VncAuth {
    /** Maximale wirksame Passwortlänge im VNC-Verfahren. */
    const val MAX_PASSWORD = 8

    /** Antwort auf die 16-Byte-Challenge des Servers. */
    fun response(challenge: ByteArray, password: String): ByteArray {
        require(challenge.size == 16) { "challenge must be 16 bytes" }
        return des(key(password.toByteArray(Charsets.ISO_8859_1)), challenge)
    }

    /**
     * Inhalt einer TigerVNC-Passwortdatei (`-PasswordFile`): das Passwort,
     * mit dem festen VNC-Schlüssel DES-verschlüsselt (wie `vncpasswd -f`).
     */
    fun obfuscatedPasswordFile(password: String): ByteArray {
        val plain = ByteArray(8)
        password.toByteArray(Charsets.ISO_8859_1).copyInto(plain, endIndex = minOf(8, password.length))
        val engine = DESEngine().apply { init(true, KeyParameter(FIXED_KEY)) }
        val out = ByteArray(8)
        engine.processBlock(plain, 0, out, 0)
        return out
    }

    /** Zufälliges Passwort aus druckbaren ASCII-Zeichen (8 Zeichen = volle Länge). */
    fun randomPassword(random: SecureRandom = SecureRandom()): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789-_.:+!"
        return String(CharArray(MAX_PASSWORD) { alphabet[random.nextInt(alphabet.length)] })
    }

    private fun key(password: ByteArray): ByteArray {
        val key = ByteArray(8)
        for (i in 0 until minOf(8, password.size)) key[i] = reverseBits(password[i])
        return key
    }

    private fun des(key: ByteArray, data: ByteArray): ByteArray {
        val engine = DESEngine().apply { init(true, KeyParameter(key)) }
        val out = ByteArray(data.size)
        var i = 0
        while (i < data.size) {
            engine.processBlock(data, i, out, i)
            i += 8
        }
        return out
    }

    private fun reverseBits(b: Byte): Byte = (Integer.reverse(b.toInt() and 0xFF) ushr 24).toByte()

    /**
     * Fester Schlüssel von vncpasswd: d3des-„fixedkey“ {23,82,107,6,35,78,88,7},
     * für Standard-DES bitgespiegelt (d3des liest Schlüsselbits in umgekehrter Reihenfolge).
     */
    private val FIXED_KEY = byteArrayOf(0x17, 0x52, 0x6b, 0x06, 0x23, 0x4e, 0x58, 0x07).map(::reverseBits).toByteArray()
}
