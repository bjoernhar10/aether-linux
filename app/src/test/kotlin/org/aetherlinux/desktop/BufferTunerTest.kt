package org.aetherlinux.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BufferTunerTest {
    @Test
    fun `waechst nur bei neuen Aussetzern und bis zur Kapazitaet`() {
        val t = AudioBridge.BufferTuner(capacity = 9_600, minimum = 512)
        assertEquals(960, t.frames) // 20 ms
        assertNull(t.underruns(0))
        assertEquals(1_440, t.underruns(1))
        assertNull(t.underruns(1))
        repeat(20) { t.underruns(2 + it) }
        assertEquals(9_600, t.frames)
        assertNull(t.underruns(100))
    }

    @Test
    fun `Mindestpuffer des Geraets hat Vorrang`() {
        assertEquals(4_000, AudioBridge.BufferTuner(capacity = 9_600, minimum = 4_000).frames)
    }
}
