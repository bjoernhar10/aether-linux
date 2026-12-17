package org.aetherlinux.engine.desktop.vnc

/**
 * Übersetzt Tastenereignisse (Android-Keycode + von der Android-Belegung
 * erzeugtes Zeichen) in RFB-KeyEvents (ADR-031). Merkt sich, welcher Keysym
 * für eine gedrückte Taste gesendet wurde, damit das Loslassen denselben
 * Keysym freigibt – auch wenn sich zwischendurch die Modifikatoren ändern.
 *
 * Tottasten (^, ´, ` auf deutschem QWERTZ) werden lokal komponiert:
 * `^` dann `a` ergibt `â`; folgt kein kombinierbares Zeichen, werden Akzent
 * und Zeichen einzeln gesendet.
 */
class KeyTranslator(
    /** Komposition Akzent + Zeichen (Android: `KeyEvent.getDeadChar`), 0 = nicht kombinierbar. */
    private val compose: (accent: Int, char: Int) -> Int,
) {
    /** Ein RFB-KeyEvent. */
    data class Key(val keysym: Int, val down: Boolean)

    private val pressed = HashMap<Int, Int>()
    private var pendingAccent = 0

    /**
     * @param unicodeChar Zeichen gemäß Android-Belegung **ohne** Strg/Alt/Meta
     *   (AltGr bleibt enthalten); 0 = kein Zeichen.
     * @param deadKey true, wenn [unicodeChar] ein Tottasten-Akzent ist.
     * @return zu sendende Ereignisse; null = Taste nicht verarbeitet (System).
     */
    fun keyDown(keyCode: Int, unicodeChar: Int, deadKey: Boolean = false): List<Key>? {
        pressed[keyCode]?.let { keysym ->
            // Autowiederholung: erneutes Drücken desselben Keysyms
            return if (keysym == NONE) emptyList() else listOf(Key(keysym, true))
        }
        Keysyms.modifier(keyCode)?.let { return press(keyCode, it) }
        if (Keysyms.isAltGr(keyCode) || keyCode in IGNORED_LOCKS) {
            pressed[keyCode] = NONE
            return emptyList()
        }
        Keysyms.special(keyCode)?.let { keysym ->
            val out = flushAccent()
            return out + press(keyCode, keysym)
        }
        if (unicodeChar == 0) return null
        if (deadKey) {
            val previous = flushAccent()
            pendingAccent = unicodeChar
            pressed[keyCode] = NONE
            return previous
        }
        var char = unicodeChar
        val out = ArrayList<Key>()
        if (pendingAccent != 0) {
            val composed = compose(pendingAccent, char)
            if (composed != 0) char = composed else out += flushAccent()
            pendingAccent = 0
        }
        return out + press(keyCode, Keysyms.forCodePoint(char))
    }

    fun keyUp(keyCode: Int): List<Key>? {
        val keysym = pressed.remove(keyCode) ?: return null
        return if (keysym == NONE) emptyList() else listOf(Key(keysym, false))
    }

    /** Text einer Bildschirmtastatur: jedes Zeichen als Drücken + Loslassen. */
    fun type(text: String): List<Key> = buildList {
        text.codePoints().forEach { cp ->
            val keysym = Keysyms.forCodePoint(cp)
            add(Key(keysym, true)); add(Key(keysym, false))
        }
    }

    /** Lässt alle gedrückten Tasten los (Fokusverlust, Trennung). */
    fun releaseAll(): List<Key> {
        val out = pressed.values.filter { it != NONE }.distinct().map { Key(it, false) }
        pressed.clear()
        pendingAccent = 0
        return out
    }

    private fun press(keyCode: Int, keysym: Int): List<Key> {
        pressed[keyCode] = keysym
        return listOf(Key(keysym, true))
    }

    private fun flushAccent(): List<Key> {
        if (pendingAccent == 0) return emptyList()
        val keysym = Keysyms.forCodePoint(spacing(pendingAccent))
        pendingAccent = 0
        return listOf(Key(keysym, true), Key(keysym, false))
    }

    private companion object {
        const val NONE = 0
        /** Feststell-/Num-Taste: der Zustand steckt bereits im Zeichen von Android. */
        val IGNORED_LOCKS = setOf(Keysyms.Android.CAPS_LOCK, Keysyms.Android.NUM_LOCK)

        /** Kombinierende Akzente (U+0300…) als druckbare Zeichen senden. */
        fun spacing(accent: Int): Int = when (accent) {
            0x0300 -> '`'.code
            0x0301 -> 0xb4 // ´
            0x0302 -> '^'.code
            0x0303 -> '~'.code
            0x0308 -> 0xa8 // ¨
            else -> accent
        }
    }
}

/**
 * Sammelt Bruchteile von Scrollbewegungen (Trackpads, Zwei-Finger-Gesten)
 * und liefert ganze Mausrad-Rasten.
 */
class ScrollAccumulator(private val stepSize: Float = 1f) {
    private var rest = 0f

    /** @return Anzahl Rasten; positiv = in Richtung des Werts. */
    fun add(amount: Float): Int {
        rest += amount
        val steps = (rest / stepSize).toInt()
        rest -= steps * stepSize
        return steps
    }

    fun reset() {
        rest = 0f
    }
}
