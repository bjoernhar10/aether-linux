package org.aetherlinux.engine.terminal

/** Größe eines Terminals in Zeichenzellen. */
data class TerminalSize(val columns: Int, val rows: Int) {
    init {
        require(columns in 1..MAX_DIMENSION && rows in 1..MAX_DIMENSION) { "invalid terminal size ${columns}x$rows" }
    }

    companion object {
        const val MAX_DIMENSION = 1000

        /** Berechnet die Zellenanzahl für eine Fläche in Pixeln (mindestens 1×1). */
        fun fromPixels(widthPx: Int, heightPx: Int, cellWidthPx: Float, cellHeightPx: Float): TerminalSize {
            require(cellWidthPx > 0f && cellHeightPx > 0f) { "cell size must be positive" }
            val cols = (widthPx / cellWidthPx).toInt().coerceIn(1, MAX_DIMENSION)
            val rows = (heightPx / cellHeightPx).toInt().coerceIn(1, MAX_DIMENSION)
            return TerminalSize(cols, rows)
        }
    }
}

/** Zustand des Prozesses hinter einer Terminal-Sitzung. */
sealed interface TerminalState {
    /** Angelegt, Prozess noch nicht gestartet (Start erfolgt mit der ersten Größe). */
    data object Starting : TerminalState
    data class Running(val pid: Int) : TerminalState
    /** Beendet; [exitCode] ≥ 0 ist der Exit-Status, < 0 das negierte Signal. */
    data class Exited(val exitCode: Int) : TerminalState
}
