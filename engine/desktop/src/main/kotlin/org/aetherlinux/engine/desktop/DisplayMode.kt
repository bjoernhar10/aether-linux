package org.aetherlinux.engine.desktop

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Auflösung und Skalierung des Linux-Desktops. */
data class DisplayMode(val width: Int, val height: Int, val scale: Float) {
    /** X11-DPI (Xft.dpi): 96 dpi entsprechen Skalierung 1. */
    val dpi: Int get() = (96 * scale).roundToInt()

    init {
        require(width > 0 && height > 0) { "invalid size ${width}x$height" }
        require(width % 2 == 0 && height % 2 == 0) { "dimensions must be even" }
        require(scale > 0f) { "scale must be positive" }
    }
}

object DisplayModeCalculator {
    /**
     * Desktop-Modus für ein Android-Fenster. Android 16 erzwingt bei
     * targetSdk 36 frei veränderbare Fenster auf großen Displays – der
     * Desktop muss jeder Fenstergröße folgen (ARCHITECTURE.md §5).
     *
     * Ohne GPU-Beschleunigung (llvmpipe) begrenzt [maxPixels] die
     * gerenderte Fläche; das Seitenverhältnis bleibt erhalten.
     * Die Skalierung wird aus der Pixeldichte abgeleitet (160 dpi = 1.0)
     * und auf Viertelschritte gerundet.
     */
    fun forWindow(
        widthPx: Int,
        heightPx: Int,
        densityDpi: Int,
        maxPixels: Long = 1920L * 1280L,
        /** Vom Benutzer gewählte Skalierung (null = aus der Pixeldichte). */
        userScale: Float? = null,
    ): DisplayMode {
        require(widthPx > 0 && heightPx > 0 && densityDpi > 0 && maxPixels > 0)
        val pixels = widthPx.toLong() * heightPx
        val factor = if (pixels > maxPixels) sqrt(maxPixels.toDouble() / pixels) else 1.0
        val w = even((widthPx * factor).toInt())
        val h = even((heightPx * factor).toInt())
        val rawScale = densityDpi / 160f * factor.toFloat()
        val scale = ((userScale ?: rawScale) * 4).roundToInt() / 4f
        return DisplayMode(w, h, scale.coerceIn(1f, 3f))
    }

    private fun even(v: Int) = (v - v % 2).coerceAtLeast(2)
}

/** Zustand der Desktop-Sitzung. */
sealed interface DesktopState {
    data object Stopped : DesktopState
    data object Starting : DesktopState
    data class Running(val mode: DisplayMode) : DesktopState
    data object Stopping : DesktopState
    data class Failed(val reason: String) : DesktopState
}
