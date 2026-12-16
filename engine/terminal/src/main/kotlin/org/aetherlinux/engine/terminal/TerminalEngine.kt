package org.aetherlinux.engine.terminal

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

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

sealed interface TerminalState {
    data object Starting : TerminalState
    data object Running : TerminalState
    data class Exited(val exitCode: Int?) : TerminalState
}

/**
 * Eine interaktive Sitzung über ein Pseudo-Terminal.
 * Implementierung (PTY über JNI, Terminal-Emulation) folgt in Phase 3.
 */
interface TerminalSession {
    val state: StateFlow<TerminalState>
    /** Rohdaten vom PTY (VT100/xterm-Escape-Sequenzen). */
    val output: Flow<ByteArray>
    suspend fun write(bytes: ByteArray)
    suspend fun resize(size: TerminalSize)
    suspend fun close()
}

/** Erzeugt Terminal-Sitzungen in einer Linux-Instanz. */
interface TerminalEngine {
    suspend fun open(instanceId: String, size: TerminalSize): TerminalSession
}
