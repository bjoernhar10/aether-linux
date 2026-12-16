package org.aetherlinux.engine.terminal

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalShortcutsTest {
    private fun r(keyCode: Int, base: Char, shifted: Char, ctrl: Boolean = true, shift: Boolean = false, alt: Boolean = false) =
        TerminalShortcuts.resolve(keyCode, base.code, shifted.code, ctrl, shift, alt, meta = false)

    @Test
    fun `Strg+Buchstabe bleibt beim Terminal`() {
        // Strg+C, Strg+D, Strg+W, Strg+T, Strg+B (tmux-Präfix), Strg+V
        for (c in "cdwtbvoe") assertNull("Strg+$c", r(KeyEvent.KEYCODE_A, c, c.uppercaseChar()))
        // Alt-Kombinationen (z. B. Alt+B in bash) ebenfalls
        assertNull(r(KeyEvent.KEYCODE_B, 'b', 'B', ctrl = false, alt = true))
        assertNull(r(KeyEvent.KEYCODE_T, 't', 'T', ctrl = true, shift = true, alt = true))
    }

    @Test
    fun `Strg+Umschalt-Kürzel für Tabs, Kopieren, Teilen`() {
        assertEquals(TerminalAction.NEW_TAB, r(KeyEvent.KEYCODE_T, 't', 'T', shift = true))
        assertEquals(TerminalAction.CLOSE_TAB, r(KeyEvent.KEYCODE_W, 'w', 'W', shift = true))
        assertEquals(TerminalAction.COPY, r(KeyEvent.KEYCODE_C, 'c', 'C', shift = true))
        assertEquals(TerminalAction.PASTE, r(KeyEvent.KEYCODE_V, 'v', 'V', shift = true))
        assertEquals(TerminalAction.SPLIT_SIDE_BY_SIDE, r(KeyEvent.KEYCODE_D, 'd', 'D', shift = true))
        assertEquals(TerminalAction.SPLIT_STACKED, r(KeyEvent.KEYCODE_E, 'e', 'E', shift = true))
        assertEquals(TerminalAction.FOCUS_OTHER_PANE, r(KeyEvent.KEYCODE_O, 'o', 'O', shift = true))
    }

    @Test
    fun `Tab-Wechsel und Umschalt+Einfg`() {
        assertEquals(TerminalAction.NEXT_TAB, r(KeyEvent.KEYCODE_TAB, '\t', '\t'))
        assertEquals(TerminalAction.PREVIOUS_TAB, r(KeyEvent.KEYCODE_TAB, '\t', '\t', shift = true))
        assertNull("Tab allein geht an die Shell", r(KeyEvent.KEYCODE_TAB, '\t', '\t', ctrl = false))
        assertEquals(TerminalAction.PASTE, r(KeyEvent.KEYCODE_INSERT, 0.toChar(), 0.toChar(), ctrl = false, shift = true))
    }

    @Test
    fun `Schriftgröße auf deutscher QWERTZ-Tastatur nach Zeichen statt Keycode`() {
        // QWERTZ: „+“ liegt auf KEYCODE_RIGHT_BRACKET, „-“ auf KEYCODE_SLASH, „ß“ auf KEYCODE_MINUS.
        assertEquals(TerminalAction.FONT_LARGER, r(KeyEvent.KEYCODE_RIGHT_BRACKET, '+', '*'))
        assertEquals(TerminalAction.FONT_SMALLER, r(KeyEvent.KEYCODE_SLASH, '-', '_'))
        assertNull("Strg+ß ist kein Kürzel", r(KeyEvent.KEYCODE_MINUS, 'ß', '?'))
        assertEquals(TerminalAction.FONT_RESET, r(KeyEvent.KEYCODE_0, '0', '='))
        // QWERTZ: „z“ liegt auf KEYCODE_Y – Kürzel folgen dem Zeichen.
        assertNull(r(KeyEvent.KEYCODE_Y, 'z', 'Z', shift = true))
    }

    @Test
    fun `Schriftgröße auf US-Tastatur`() {
        assertEquals(TerminalAction.FONT_LARGER, r(KeyEvent.KEYCODE_EQUALS, '=', '+'))
        assertEquals(TerminalAction.FONT_LARGER, r(KeyEvent.KEYCODE_EQUALS, '=', '+', shift = true))
        assertEquals(TerminalAction.FONT_SMALLER, r(KeyEvent.KEYCODE_MINUS, '-', '_'))
        assertNull("Strg+Umschalt+- (Strg+_) bleibt beim Terminal", r(KeyEvent.KEYCODE_MINUS, '-', '_', shift = true))
    }

    @Test
    fun `Einstellungen begrenzen Schriftgröße und Sondertasten`() {
        assertEquals(TerminalSettings.MAX_FONT_SIZE_SP, TerminalSettings().withFontSize(99).fontSizeSp)
        assertEquals(TerminalSettings.MIN_FONT_SIZE_SP, TerminalSettings().withFontSize(1).fontSizeSp)
        assertEquals(false, TerminalSettings().showExtraKeys(hardwareKeyboard = true))
        assertEquals(true, TerminalSettings().showExtraKeys(hardwareKeyboard = false))
        assertEquals(true, TerminalSettings(extraKeys = ExtraKeysMode.ALWAYS).showExtraKeys(true))
    }
}
