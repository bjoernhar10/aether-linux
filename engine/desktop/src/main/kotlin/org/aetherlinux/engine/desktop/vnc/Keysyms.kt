package org.aetherlinux.engine.desktop.vnc

/**
 * Abbildung von Android-Tasten auf X11-Keysyms (RFB KeyEvent).
 *
 * Strategie (ADR-031): Zeichentasten werden als das **Zeichen** gesendet,
 * das die Android-Tastaturbelegung erzeugt (deutsches QWERTZ, AltGr,
 * Tottasten) – nicht als Tastenposition. Xvnc ordnet Keysyms, die in seiner
 * Belegung fehlen (z. B. €, ß, Emoji), selbst einen Keycode zu. Damit ist das
 * Ergebnis unabhängig von der Tastaturbelegung im Linux-Gast.
 * Funktions-, Steuer- und Modifikatortasten werden als Keysyms gesendet.
 *
 * Android-Keycodes stehen hier als Zahlen (stabile Plattformkonstanten aus
 * `android.view.KeyEvent`), damit das Modul ohne Android testbar bleibt.
 */
object Keysyms {
    const val BACKSPACE = 0xff08
    const val TAB = 0xff09
    const val RETURN = 0xff0d
    const val ESCAPE = 0xff1b
    const val DELETE = 0xffff
    const val HOME = 0xff50
    const val LEFT = 0xff51
    const val UP = 0xff52
    const val RIGHT = 0xff53
    const val DOWN = 0xff54
    const val PAGE_UP = 0xff55
    const val PAGE_DOWN = 0xff56
    const val END = 0xff57
    const val INSERT = 0xff63
    const val MENU = 0xff67
    const val F1 = 0xffbe
    const val SHIFT_L = 0xffe1
    const val SHIFT_R = 0xffe2
    const val CONTROL_L = 0xffe3
    const val CONTROL_R = 0xffe4
    const val CAPS_LOCK = 0xffe5
    const val ALT_L = 0xffe9
    const val SUPER_L = 0xffeb
    const val SUPER_R = 0xffec
    const val ISO_LEVEL3_SHIFT = 0xfe03
    const val PRINT = 0xff61
    const val SCROLL_LOCK = 0xff14
    const val PAUSE = 0xff13
    const val NUM_LOCK = 0xff7f
    const val KP_ENTER = 0xff8d

    /** Android-Keycodes (android.view.KeyEvent.KEYCODE_*). */
    object Android {
        const val DPAD_UP = 19
        const val DPAD_DOWN = 20
        const val DPAD_LEFT = 21
        const val DPAD_RIGHT = 22
        const val ALT_LEFT = 57
        const val ALT_RIGHT = 58
        const val SHIFT_LEFT = 59
        const val SHIFT_RIGHT = 60
        const val TAB = 61
        const val ENTER = 66
        const val DEL = 67 // Rücktaste
        const val MENU = 82
        const val PAGE_UP = 92
        const val PAGE_DOWN = 93
        const val ESCAPE = 111
        const val FORWARD_DEL = 112
        const val CTRL_LEFT = 113
        const val CTRL_RIGHT = 114
        const val CAPS_LOCK = 115
        const val SCROLL_LOCK = 116
        const val META_LEFT = 117
        const val META_RIGHT = 118
        const val SYSRQ = 120
        const val BREAK = 121
        const val MOVE_HOME = 122
        const val MOVE_END = 123
        const val INSERT = 124
        const val F1 = 131
        const val F12 = 142
        const val NUM_LOCK = 143
        const val NUMPAD_ENTER = 160
    }

    /** Modifikatortasten (werden als eigene Drück-/Loslass-Ereignisse weitergegeben). */
    fun modifier(keyCode: Int): Int? = when (keyCode) {
        Android.SHIFT_LEFT -> SHIFT_L
        Android.SHIFT_RIGHT -> SHIFT_R
        Android.CTRL_LEFT -> CONTROL_L
        Android.CTRL_RIGHT -> CONTROL_R
        Android.ALT_LEFT -> ALT_L
        // AltGr wird nicht weitergegeben: Android liefert bereits das komponierte Zeichen.
        Android.ALT_RIGHT -> null
        Android.META_LEFT -> SUPER_L
        Android.META_RIGHT -> SUPER_R
        else -> null
    }

    fun isAltGr(keyCode: Int) = keyCode == Android.ALT_RIGHT

    /** Nicht druckbare Tasten mit festem Keysym, sonst null. */
    fun special(keyCode: Int): Int? = when (keyCode) {
        Android.ESCAPE -> ESCAPE
        Android.TAB -> TAB
        Android.ENTER -> RETURN
        Android.NUMPAD_ENTER -> KP_ENTER
        Android.DEL -> BACKSPACE
        Android.FORWARD_DEL -> DELETE
        Android.INSERT -> INSERT
        Android.MOVE_HOME -> HOME
        Android.MOVE_END -> END
        Android.PAGE_UP -> PAGE_UP
        Android.PAGE_DOWN -> PAGE_DOWN
        Android.DPAD_UP -> UP
        Android.DPAD_DOWN -> DOWN
        Android.DPAD_LEFT -> LEFT
        Android.DPAD_RIGHT -> RIGHT
        Android.MENU -> MENU
        Android.CAPS_LOCK -> CAPS_LOCK
        Android.SCROLL_LOCK -> SCROLL_LOCK
        Android.NUM_LOCK -> NUM_LOCK
        Android.SYSRQ -> PRINT
        Android.BREAK -> PAUSE
        in Android.F1..Android.F12 -> F1 + (keyCode - Android.F1)
        else -> null
    }

    /**
     * Keysym eines Unicode-Zeichens: Latin-1 direkt, Steuerzeichen als
     * Funktionstasten, alles andere als Unicode-Keysym (0x01000000 + Codepunkt).
     */
    fun forCodePoint(codePoint: Int): Int = when {
        codePoint == '\n'.code || codePoint == '\r'.code -> RETURN
        codePoint == '\t'.code -> TAB
        codePoint == 0x08 -> BACKSPACE
        codePoint == 0x1b -> ESCAPE
        codePoint in 0x20..0x7e || codePoint in 0xa0..0xff -> codePoint
        else -> 0x01000000 or codePoint
    }
}
