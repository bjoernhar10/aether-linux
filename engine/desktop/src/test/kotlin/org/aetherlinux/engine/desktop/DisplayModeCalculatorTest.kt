package org.aetherlinux.engine.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayModeCalculatorTest {
    @Test
    fun keepsSmallWindowsNative() {
        val mode = DisplayModeCalculator.forWindow(1280, 800, 160)
        assertEquals(DisplayMode(1280, 800, 1f), mode)
    }

    @Test
    fun downscalesTabletFullscreenToPixelBudget() {
        // Alexa Tablet 12 Pro: 2800×1840 bei ~280 dpi
        val mode = DisplayModeCalculator.forWindow(2800, 1840, 280)
        assertTrue(mode.width.toLong() * mode.height <= 1920L * 1280L)
        assertEquals(2800.0 / 1840.0, mode.width.toDouble() / mode.height, 0.01)
        assertEquals(0, mode.width % 2)
        assertTrue(mode.scale >= 1f)
    }

    @Test
    fun oddWindowSizesBecomeEven() {
        val mode = DisplayModeCalculator.forWindow(1001, 701, 160)
        assertEquals(1000, mode.width)
        assertEquals(700, mode.height)
    }
}
