package org.aetherlinux.engine.desktop.vnc

/**
 * Bildpuffer des entfernten Desktops: ARGB-Pixel (Alpha immer 0xFF), Zeile
 * für Zeile. Wird vom Lese-Thread des [RfbClient] beschrieben; die Anzeige
 * liest unter [lock].
 */
class Framebuffer(width: Int, height: Int) {
    val lock = Any()

    var width: Int = width
        private set
    var height: Int = height
        private set
    var pixels: IntArray = IntArray(width * height)
        private set

    internal fun resize(width: Int, height: Int) {
        synchronized(lock) {
            if (width == this.width && height == this.height) return
            this.width = width
            this.height = height
            pixels = IntArray(width * height)
        }
    }

    internal fun fill(x: Int, y: Int, w: Int, h: Int, color: Int) {
        for (row in y until y + h) {
            val start = row * width + x
            pixels.fill(color, start, start + w)
        }
    }

    internal fun copyRect(srcX: Int, srcY: Int, x: Int, y: Int, w: Int, h: Int) {
        // Zeilenreihenfolge je nach Überlappung wählen.
        if (srcY < y) {
            for (row in h - 1 downTo 0) System.arraycopy(pixels, (srcY + row) * width + srcX, pixels, (y + row) * width + x, w)
        } else {
            for (row in 0 until h) System.arraycopy(pixels, (srcY + row) * width + srcX, pixels, (y + row) * width + x, w)
        }
    }

    /** Farbwert eines Pixels (Tests, Diagnose). */
    fun pixel(x: Int, y: Int): Int = synchronized(lock) { pixels[y * width + x] }

    /** Anzahl unterschiedlicher Farben (Diagnose: „ist etwas gezeichnet?“). */
    fun distinctColors(limit: Int = 4096): Int = synchronized(lock) {
        val seen = HashSet<Int>()
        for (p in pixels) {
            if (seen.add(p) && seen.size >= limit) break
        }
        seen.size
    }
}
