package org.aetherlinux.engine.terminal

/** Sondertasten, unabhängig von Android-KeyCodes. */
enum class TerminalKey { ENTER, BACKSPACE, TAB, ESCAPE, UP, DOWN, LEFT, RIGHT, HOME, END, PAGE_UP, PAGE_DOWN, INSERT, DELETE, F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12 }

/** Übersetzt Tasten in Byte-Folgen (xterm-Konvention). */
object KeyEncoder {

    fun encode(key: TerminalKey, applicationCursorKeys: Boolean, shift: Boolean = false, alt: Boolean = false, ctrl: Boolean = false): ByteArray {
        val mod = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
        fun cursor(c: Char) = when {
            mod > 1 -> "\u001b[1;$mod$c"
            applicationCursorKeys -> "\u001bO$c"
            else -> "\u001b[$c"
        }
        fun tilde(n: Int) = if (mod > 1) "\u001b[$n;$mod~" else "\u001b[$n~"
        val s = when (key) {
            TerminalKey.ENTER -> "\r"
            TerminalKey.BACKSPACE -> if (ctrl) "\u0008" else "\u007f"
            TerminalKey.TAB -> if (shift) "\u001b[Z" else "\t"
            TerminalKey.ESCAPE -> "\u001b"
            TerminalKey.UP -> cursor('A')
            TerminalKey.DOWN -> cursor('B')
            TerminalKey.RIGHT -> cursor('C')
            TerminalKey.LEFT -> cursor('D')
            TerminalKey.HOME -> cursor('H')
            TerminalKey.END -> cursor('F')
            TerminalKey.PAGE_UP -> tilde(5)
            TerminalKey.PAGE_DOWN -> tilde(6)
            TerminalKey.INSERT -> tilde(2)
            TerminalKey.DELETE -> tilde(3)
            TerminalKey.F1 -> if (mod > 1) "\u001b[1;${mod}P" else "\u001bOP"
            TerminalKey.F2 -> if (mod > 1) "\u001b[1;${mod}Q" else "\u001bOQ"
            TerminalKey.F3 -> if (mod > 1) "\u001b[1;${mod}R" else "\u001bOR"
            TerminalKey.F4 -> if (mod > 1) "\u001b[1;${mod}S" else "\u001bOS"
            TerminalKey.F5 -> tilde(15)
            TerminalKey.F6 -> tilde(17)
            TerminalKey.F7 -> tilde(18)
            TerminalKey.F8 -> tilde(19)
            TerminalKey.F9 -> tilde(20)
            TerminalKey.F10 -> tilde(21)
            TerminalKey.F11 -> tilde(23)
            TerminalKey.F12 -> tilde(24)
        }
        val prefix = if (alt && key in setOf(TerminalKey.ENTER, TerminalKey.BACKSPACE, TerminalKey.TAB, TerminalKey.ESCAPE)) "\u001b" else ""
        return (prefix + s).toByteArray(Charsets.UTF_8)
    }

    /** Druckbares Zeichen mit Modifikatoren (Ctrl+A → 0x01, Alt → ESC-Präfix). */
    fun encodeChar(codePoint: Int, ctrl: Boolean = false, alt: Boolean = false): ByteArray {
        val base = if (ctrl) controlCode(codePoint) else null
        val bytes = if (base != null) byteArrayOf(base.toByte()) else String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8)
        return if (alt) byteArrayOf(0x1B) + bytes else bytes
    }

    private fun controlCode(codePoint: Int): Int? = when (codePoint) {
        in 'a'.code..'z'.code -> codePoint - 'a'.code + 1
        in 'A'.code..'Z'.code -> codePoint - 'A'.code + 1
        '@'.code, ' '.code, '2'.code -> 0
        '['.code, '3'.code -> 27
        '\\'.code, '4'.code -> 28
        ']'.code, '5'.code -> 29
        '^'.code, '6'.code -> 30
        '_'.code, '/'.code, '7'.code, '-'.code -> 31
        '8'.code, '?'.code -> 127
        else -> null
    }

    /** Einfügen: bei aktivem Bracketed-Paste-Modus eingerahmt, Zeilenenden als CR. */
    fun paste(text: String, bracketed: Boolean): ByteArray {
        val normalized = text.replace("\r\n", "\r").replace('\n', '\r').replace("\u001b[201~", "")
        return (if (bracketed) "\u001b[200~$normalized\u001b[201~" else normalized).toByteArray(Charsets.UTF_8)
    }
}
