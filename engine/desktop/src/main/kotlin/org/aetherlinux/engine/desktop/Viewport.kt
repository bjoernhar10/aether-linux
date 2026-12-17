package org.aetherlinux.engine.desktop

import kotlin.math.roundToInt

/**
 * Abbildung zwischen Ansicht (Android-Pixel) und Framebuffer (Desktop-Pixel):
 * der Desktop wird mit erhaltenem Seitenverhältnis eingepasst und zentriert;
 * zusätzlich kann er gezoomt ([zoom] ≥ 1) und verschoben werden.
 */
class Viewport(
    val viewWidth: Int,
    val viewHeight: Int,
    val frameWidth: Int,
    val frameHeight: Int,
    zoom: Float = 1f,
    panX: Float = 0f,
    panY: Float = 0f,
) {
    val zoom: Float = zoom.coerceIn(1f, MAX_ZOOM)

    /** Ansichtspixel je Desktop-Pixel. */
    val scale: Float = if (viewWidth <= 0 || viewHeight <= 0 || frameWidth <= 0 || frameHeight <= 0) 1f
    else minOf(viewWidth.toFloat() / frameWidth, viewHeight.toFloat() / frameHeight) * this.zoom

    val contentWidth: Float get() = frameWidth * scale
    val contentHeight: Float get() = frameHeight * scale

    /** Linke obere Ecke des Desktops in der Ansicht. */
    val left: Float
    val top: Float

    init {
        left = clampOffset(viewWidth, contentWidth, panX)
        top = clampOffset(viewHeight, contentHeight, panY)
    }

    /** Verschiebung, die dieser Viewport tatsächlich verwendet (nach Begrenzung). */
    val panX: Float get() = left - (viewWidth - contentWidth) / 2f
    val panY: Float get() = top - (viewHeight - contentHeight) / 2f

    fun toFrameX(viewX: Float): Int = ((viewX - left) / scale).toInt().coerceIn(0, frameWidth - 1)
    fun toFrameY(viewY: Float): Int = ((viewY - top) / scale).toInt().coerceIn(0, frameHeight - 1)
    fun toViewX(frameX: Int): Float = left + frameX * scale
    fun toViewY(frameY: Int): Float = top + frameY * scale

    /** Neuer Viewport mit Zoom um den Ansichtspunkt ([focusX], [focusY]). */
    fun zoomed(factor: Float, focusX: Float, focusY: Float): Viewport {
        val newZoom = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val ratio = newZoom / zoom
        // Der Desktop-Punkt unter dem Fokus bleibt an seiner Stelle.
        val newLeft = focusX - (focusX - left) * ratio
        val newTop = focusY - (focusY - top) * ratio
        val base = minOf(viewWidth.toFloat() / frameWidth, viewHeight.toFloat() / frameHeight) * newZoom
        return Viewport(
            viewWidth, viewHeight, frameWidth, frameHeight, newZoom,
            newLeft - (viewWidth - frameWidth * base) / 2f,
            newTop - (viewHeight - frameHeight * base) / 2f,
        )
    }

    fun panned(dx: Float, dy: Float) = Viewport(viewWidth, viewHeight, frameWidth, frameHeight, zoom, panX + dx, panY + dy)

    private fun clampOffset(view: Int, content: Float, pan: Float): Float {
        val centered = (view - content) / 2f
        if (content <= view) return centered
        return (centered + pan).coerceIn(view - content, 0f)
    }

    override fun toString() = "Viewport(${viewWidth}x$viewHeight ← ${frameWidth}x$frameHeight, scale=${(scale * 100).roundToInt() / 100f})"

    companion object {
        const val MAX_ZOOM = 4f
    }
}
