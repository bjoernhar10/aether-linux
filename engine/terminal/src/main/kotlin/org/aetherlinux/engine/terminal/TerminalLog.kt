package org.aetherlinux.engine.terminal

import android.util.Log

/**
 * Protokollierung der Termux-Terminal-Engine ohne Terminal-Inhalte.
 *
 * Die Engine meldet unbekannte Escape-Sequenzen samt ihrem Inhalt (z. B.
 * OSC-52-Zwischenablage, DCS-Strings, Sixel-Daten). Diese stammen aus der
 * Ausgabe von Gast-Programmen und können Passwörter oder andere private
 * Daten enthalten. Ins Android-Log gelangt deshalb nur der feste
 * Meldungstext bis zum ersten Trennzeichen und bei Ausnahmen nur deren Typ.
 */
object TerminalLog {
    private const val MAX = 80
    private val CUT = charArrayOf(':', '=', '\'', '"', '\n', '\r', '\u001b')

    /** Fester Anfang der Meldung, ohne angehängte Terminaldaten. */
    fun redact(message: String?): String {
        if (message.isNullOrEmpty()) return ""
        val end = message.indexOfAny(CUT).let { if (it < 0) message.length else it }
        val head = message.substring(0, minOf(end, MAX)).filter { !it.isISOControl() }.trimEnd()
        return if (end < message.length || message.length > MAX) "$head … (Inhalt unterdrückt)" else head
    }

    fun error(tag: String?, message: String?, e: Throwable? = null) {
        Log.e(tag ?: TAG, redact(message) + (e?.let { " [${it.javaClass.name}]" } ?: ""))
    }

    fun warn(tag: String?, message: String?) {
        Log.w(tag ?: TAG, redact(message))
    }

    private const val TAG = "AetherTerminal"
}
