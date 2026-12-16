package org.aetherlinux.engine.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalSizeTest {
    @Test
    fun computesCellsFromPixels() {
        assertEquals(TerminalSize(120, 40), TerminalSize.fromPixels(1200, 800, 10f, 20f))
    }

    @Test
    fun clampsToAtLeastOneCell() {
        assertEquals(TerminalSize(1, 1), TerminalSize.fromPixels(3, 3, 10f, 20f))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroCellSize() {
        TerminalSize.fromPixels(100, 100, 0f, 10f)
    }
}
