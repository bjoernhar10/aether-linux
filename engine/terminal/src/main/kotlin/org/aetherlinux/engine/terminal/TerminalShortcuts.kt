package org.aetherlinux.engine.terminal

import android.view.KeyEvent

/** App-Aktionen, die über Tastenkürzel im Terminal ausgelöst werden. */
enum class TerminalAction {
    NEW_TAB, CLOSE_TAB, NEXT_TAB, PREVIOUS_TAB,
    COPY, PASTE,
    SPLIT_SIDE_BY_SIDE, SPLIT_STACKED, FOCUS_OTHER_PANE,
    FONT_LARGER, FONT_SMALLER, FONT_RESET,
}

/**
 * Tastenkürzel des Terminals (ADR-028). Alle Kürzel liegen auf
 * Strg+Umschalt bzw. Strg+Tab/Umschalt+Einfg, damit Strg+Buchstabe, Alt+…
 * und Funktionstasten unverändert bei bash, tmux und Neovim ankommen.
 *
 * Buchstaben werden über das **Zeichen** des Tastaturlayouts erkannt, nicht
 * über den Keycode: Auf einer deutschen QWERTZ-Tastatur liegt z. B. „+“ auf
 * dem Keycode von „]“ und „-“ auf dem von „/“.
 */
object TerminalShortcuts {

    /**
     * @param baseChar Zeichen der Taste ohne Modifikatoren (z. B. `'t'`), 0 wenn keins
     * @param shiftedChar Zeichen mit Umschalt, ohne Strg/Alt (z. B. `'+'`), 0 wenn keins
     */
    fun resolve(
        keyCode: Int,
        baseChar: Int,
        shiftedChar: Int,
        ctrl: Boolean,
        shift: Boolean,
        alt: Boolean,
        meta: Boolean,
    ): TerminalAction? {
        if (alt || meta) return null
        if (keyCode == KeyEvent.KEYCODE_TAB && ctrl) return if (shift) TerminalAction.PREVIOUS_TAB else TerminalAction.NEXT_TAB
        if (keyCode == KeyEvent.KEYCODE_INSERT && shift && !ctrl) return TerminalAction.PASTE
        if (!ctrl) return null
        if (shift) {
            when (Character.toLowerCase(baseChar).toChar()) {
                't' -> return TerminalAction.NEW_TAB
                'w' -> return TerminalAction.CLOSE_TAB
                'c' -> return TerminalAction.COPY
                'v' -> return TerminalAction.PASTE
                'd' -> return TerminalAction.SPLIT_SIDE_BY_SIDE
                'e' -> return TerminalAction.SPLIT_STACKED
                'o' -> return TerminalAction.FOCUS_OTHER_PANE
            }
        }
        val effective = if (shift) shiftedChar else baseChar
        return when (effective.toChar()) {
            '+', '=' -> TerminalAction.FONT_LARGER
            '-' -> if (shift) null else TerminalAction.FONT_SMALLER
            '0' -> if (shift) null else TerminalAction.FONT_RESET
            else -> null
        }
    }

    /** Für [KeyEvent]s: Zeichen aus dem aktiven Layout bestimmen und auflösen. */
    fun resolve(event: KeyEvent): TerminalAction? {
        if (event.action != KeyEvent.ACTION_DOWN) return null
        val baseChar = event.getUnicodeChar(0)
        val shiftedChar = event.getUnicodeChar(KeyEvent.META_SHIFT_ON)
        return resolve(event.keyCode, baseChar, shiftedChar, event.isCtrlPressed, event.isShiftPressed, event.isAltPressed, event.isMetaPressed)
    }

    /** Übersicht für die Hilfe in der App. */
    val HELP: List<Pair<String, String>> = listOf(
        "Strg+Umschalt+T" to "Neuer Tab",
        "Strg+Umschalt+W" to "Tab schließen",
        "Strg+Tab / Strg+Umschalt+Tab" to "Nächster / vorheriger Tab",
        "Strg+Umschalt+C" to "Auswahl kopieren",
        "Strg+Umschalt+V, Umschalt+Einfg" to "Einfügen",
        "Strg+Umschalt+D" to "Nebeneinander teilen (ein/aus)",
        "Strg+Umschalt+E" to "Untereinander teilen (ein/aus)",
        "Strg+Umschalt+O" to "Anderen Bereich fokussieren",
        "Strg+Plus / Strg+Minus / Strg+0" to "Schrift größer / kleiner / Standard",
    )
}
