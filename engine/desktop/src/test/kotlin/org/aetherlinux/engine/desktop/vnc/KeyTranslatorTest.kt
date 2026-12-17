package org.aetherlinux.engine.desktop.vnc

import org.aetherlinux.engine.desktop.vnc.KeyTranslator.Key
import org.aetherlinux.engine.desktop.vnc.Keysyms.Android
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyTranslatorTest {
    // Android KEYCODE_A, KEYCODE_Q, KEYCODE_GRAVE, KEYCODE_SPACE, KEYCODE_VOLUME_UP
    private val a = 29
    private val q = 45
    private val grave = 68
    private val space = 62
    private val volume = 24

    private val translator = KeyTranslator { accent, c ->
        when {
            accent == 0x0302 && c == 'a'.code -> 'â'.code
            accent == 0x0301 && c == 'e'.code -> 'é'.code
            else -> 0
        }
    }

    @Test
    fun ctrlShortcutSendsModifierAndBaseCharacter() {
        assertEquals(listOf(Key(Keysyms.CONTROL_L, true)), translator.keyDown(Android.CTRL_LEFT, 0))
        assertEquals(listOf(Key('c'.code, true)), translator.keyDown(31, 'c'.code))
        assertEquals(listOf(Key('c'.code, false)), translator.keyUp(31))
        assertEquals(listOf(Key(Keysyms.CONTROL_L, false)), translator.keyUp(Android.CTRL_LEFT))
    }

    @Test
    fun altGrIsNotForwardedButComposedCharacterIs() {
        assertEquals(emptyList<Key>(), translator.keyDown(Android.ALT_RIGHT, 0))
        assertEquals(listOf(Key('@'.code, true)), translator.keyDown(q, '@'.code))
        assertEquals(listOf(Key('@'.code, false)), translator.keyUp(q))
        assertEquals(emptyList<Key>(), translator.keyUp(Android.ALT_RIGHT))
    }

    @Test
    fun releaseUsesKeysymOfPressEvenIfModifiersChanged() {
        translator.keyDown(Android.SHIFT_LEFT, 0)
        translator.keyDown(a, 'A'.code)
        translator.keyUp(Android.SHIFT_LEFT)
        assertEquals(listOf(Key('A'.code, false)), translator.keyUp(a))
    }

    @Test
    fun autorepeatResendsPress() {
        translator.keyDown(a, 'a'.code)
        assertEquals(listOf(Key('a'.code, true)), translator.keyDown(a, 'a'.code))
    }

    @Test
    fun deadKeysCompose() {
        assertEquals(emptyList<Key>(), translator.keyDown(grave, 0x0302, deadKey = true))
        translator.keyUp(grave)
        assertEquals(listOf(Key('â'.code, true)), translator.keyDown(a, 'a'.code))
        translator.keyUp(a)
        // nicht kombinierbar: Akzent und Zeichen einzeln
        translator.keyDown(grave, 0x0302, deadKey = true)
        assertEquals(listOf(Key('^'.code, true), Key('^'.code, false), Key('q'.code, true)), translator.keyDown(q, 'q'.code))
    }

    @Test
    fun nonLatin1UsesUnicodeKeysyms() {
        assertEquals(listOf(Key(0x010020ac, true)), translator.keyDown(18, '€'.code))
        assertEquals(listOf(Key(0x01000000 or 0x1F600, true), Key(0x01000000 or 0x1F600, false)), translator.type("😀"))
    }

    @Test
    fun systemKeysAreNotHandledAndReleaseAllFreesModifiers() {
        assertNull(translator.keyDown(volume, 0))
        assertNull(translator.keyUp(volume))
        translator.keyDown(Android.CTRL_LEFT, 0)
        translator.keyDown(space, ' '.code)
        assertEquals(setOf(Key(Keysyms.CONTROL_L, false), Key(' '.code, false)), translator.releaseAll().toSet())
        assertEquals(emptyList<Key>(), translator.releaseAll())
    }

    @Test
    fun scrollAccumulatorReturnsWholeSteps() {
        val s = ScrollAccumulator(stepSize = 10f)
        assertEquals(0, s.add(4f))
        assertEquals(1, s.add(7f))
        assertEquals(-1, s.add(-12f))
        assertEquals(0, s.add(1f))
    }
}
