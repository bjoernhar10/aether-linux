package org.aetherlinux.engine.desktop

import org.junit.Assert.assertEquals
import org.junit.Test

class ViewportTest {
    @Test
    fun fitsAndCentersWithLetterbox() {
        // 2000×1000 Ansicht, 1000×800 Desktop: Höhe begrenzt → Faktor 1.25
        val v = Viewport(2000, 1000, 1000, 800)
        assertEquals(1.25f, v.scale, 1e-4f)
        assertEquals(375f, v.left, 1e-3f)
        assertEquals(0f, v.top, 1e-3f)
        assertEquals(0, v.toFrameX(375f))
        assertEquals(999, v.toFrameX(1624.9f))
        assertEquals(400, v.toFrameY(500f))
        // Klicks in den Rand werden an den Desktop-Rand geklemmt.
        assertEquals(0, v.toFrameX(10f))
        assertEquals(999, v.toFrameX(1990f))
    }

    @Test
    fun zoomKeepsFocusPointAndClampsPan() {
        val v = Viewport(1000, 1000, 1000, 1000)
        val z = v.zoomed(2f, 250f, 250f)
        assertEquals(2f, z.zoom, 1e-4f)
        assertEquals(v.toFrameX(250f), z.toFrameX(250f))
        assertEquals(v.toFrameY(250f), z.toFrameY(250f))
        // Verschieben über den Rand hinaus wird begrenzt.
        val p = z.panned(5000f, 5000f)
        assertEquals(0f, p.left, 1e-3f)
        assertEquals(0f, p.top, 1e-3f)
        assertEquals(1f, z.zoomed(0.1f, 0f, 0f).zoom, 1e-4f)
    }
}
