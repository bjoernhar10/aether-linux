package org.aetherlinux.engine.terminal

/** Farbe einer Zelle: Standard, Palettenindex (0–255) oder RGB. */
sealed interface TermColor {
    data object Default : TermColor
    data class Indexed(val index: Int) : TermColor
    data class Rgb(val rgb: Int) : TermColor
}

data class CellStyle(
    val foreground: TermColor = TermColor.Default,
    val background: TermColor = TermColor.Default,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false,
) {
    companion object {
        val DEFAULT = CellStyle()
    }
}

/** Ein zusammenhängender Textabschnitt gleicher Darstellung (für die UI). */
data class StyledRun(val text: String, val style: CellStyle)

/** Unveränderliche Momentaufnahme des sichtbaren Bildschirms. */
data class TerminalSnapshot(
    val columns: Int,
    val rows: Int,
    val lines: List<List<StyledRun>>,
    val cursorRow: Int,
    val cursorColumn: Int,
    val cursorVisible: Boolean,
    val title: String,
)

/**
 * VT100/xterm-Emulation (Teilmenge, ADR-025): genug für bash/readline,
 * pacman, less, nano, vim, htop. Keine doppelt breiten Zeichen (CJK werden
 * als eine Zelle dargestellt), keine Maus, kein Sixel.
 *
 * Nicht threadsicher: Aufrufer serialisieren [feed]/[resize]/[snapshot].
 */
class TerminalEmulator(
    columns: Int,
    rows: Int,
    private val scrollbackLimit: Int = 2_000,
    /** Antworten an das Programm (z. B. Cursor-Position auf `ESC[6n`). */
    private val onResponse: (ByteArray) -> Unit = {},
) {
    var columns = columns; private set
    var rows = rows; private set

    private class Cell(var ch: Int = ' '.code, var style: CellStyle = CellStyle.DEFAULT)

    private fun blankLine(cols: Int = columns, style: CellStyle = CellStyle.DEFAULT) = Array(cols) { Cell(' '.code, style.blankStyle()) }
    private fun CellStyle.blankStyle() = if (background == TermColor.Default && !inverse) CellStyle.DEFAULT else CellStyle(background = background, inverse = inverse)

    private var mainScreen = Array(rows) { blankLine() }
    private var altScreen = Array(rows) { blankLine() }
    private var screen = mainScreen
    private val scrollback = ArrayDeque<Array<Cell>>()
    val scrollbackSize: Int get() = scrollback.size

    private var cursorRow = 0
    private var cursorCol = 0
    private var wrapPending = false
    private var style = CellStyle.DEFAULT
    private var savedRow = 0
    private var savedCol = 0
    private var savedStyle = CellStyle.DEFAULT
    private var scrollTop = 0
    private var scrollBottom = rows - 1
    private var autoWrap = true
    private var cursorVisible = true
    private var originMode = false
    private var lineDrawingG0 = false
    private var tabStops = BooleanArray(columns) { it % 8 == 0 }
    var applicationCursorKeys = false; private set
    var bracketedPaste = false; private set
    var title = ""; private set
    /** Wird bei jeder Änderung erhöht (für die UI). */
    var version = 0L; private set

    // --- Parser-Zustand ---
    private enum class State { GROUND, ESCAPE, CSI, OSC, OSC_ESC, CHARSET, DCS, DCS_ESC }
    private var state = State.GROUND
    private val params = ArrayList<Int>()
    private var currentParam = -1
    private var privateMarker = 0.toChar()
    private var intermediate = 0.toChar()
    private val osc = StringBuilder()
    private var charsetTarget = 0.toChar()

    // --- UTF-8-Decoder über Aufrufgrenzen hinweg ---
    private var utf8Remaining = 0
    private var utf8Code = 0

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size) {
        for (i in offset until offset + length) {
            val b = data[i].toInt() and 0xFF
            if (utf8Remaining > 0) {
                if (b and 0xC0 == 0x80) {
                    utf8Code = (utf8Code shl 6) or (b and 0x3F)
                    if (--utf8Remaining == 0) process(utf8Code)
                    continue
                }
                utf8Remaining = 0
                process(REPLACEMENT)
            }
            when {
                b < 0x80 -> process(b)
                b and 0xE0 == 0xC0 -> { utf8Code = b and 0x1F; utf8Remaining = 1 }
                b and 0xF0 == 0xE0 -> { utf8Code = b and 0x0F; utf8Remaining = 2 }
                b and 0xF8 == 0xF0 -> { utf8Code = b and 0x07; utf8Remaining = 3 }
                else -> process(REPLACEMENT)
            }
        }
        version++
    }

    fun feed(text: String) = feed(text.toByteArray(Charsets.UTF_8))

    private fun process(c: Int) {
        when (state) {
            State.GROUND -> ground(c)
            State.ESCAPE -> escape(c)
            State.CSI -> csi(c)
            State.OSC -> when (c) {
                0x07 -> { finishOsc(); state = State.GROUND }
                0x1B -> state = State.OSC_ESC
                else -> if (osc.length < 4096) osc.appendCodePoint(c)
            }
            State.OSC_ESC -> { finishOsc(); state = State.GROUND; if (c != '\\'.code) process(c) }
            State.CHARSET -> {
                if (charsetTarget == '(') lineDrawingG0 = c == '0'.code
                state = State.GROUND
            }
            State.DCS -> if (c == 0x1B) state = State.DCS_ESC
            State.DCS_ESC -> state = if (c == '\\'.code) State.GROUND else State.DCS
        }
    }

    private fun ground(c: Int) {
        when (c) {
            0x1B -> { state = State.ESCAPE; intermediate = 0.toChar() }
            0x07 -> Unit
            0x08 -> { if (cursorCol > 0) cursorCol--; wrapPending = false }
            0x09 -> tab(1)
            0x0A, 0x0B, 0x0C -> lineFeed()
            0x0D -> { cursorCol = 0; wrapPending = false }
            0x0E, 0x0F -> Unit
            0x9B -> enterCsi()
            else -> if (c >= 0x20 && c != 0x7F) print(c)
        }
    }

    private fun print(code: Int) {
        val c = if (lineDrawingG0 && code in 0x5F..0x7E) DEC_GRAPHICS[code - 0x5F].code else code
        if (wrapPending && autoWrap) {
            cursorCol = 0
            lineFeed()
        }
        wrapPending = false
        val cell = screen[cursorRow][cursorCol]
        cell.ch = c
        cell.style = style
        if (cursorCol == columns - 1) wrapPending = true else cursorCol++
    }

    private fun escape(c: Int) {
        state = State.GROUND
        when (c.toChar()) {
            '[' -> enterCsi()
            ']' -> { osc.setLength(0); state = State.OSC }
            'P' -> state = State.DCS
            '(', ')', '*', '+' -> { charsetTarget = c.toChar(); state = State.CHARSET }
            '7' -> saveCursor()
            '8' -> restoreCursor()
            'D' -> lineFeed()
            'E' -> { cursorCol = 0; lineFeed() }
            'M' -> reverseIndex()
            'H' -> if (cursorCol < columns) tabStops[cursorCol] = true
            'c' -> reset()
            '=', '>' -> Unit
            else -> Unit
        }
    }

    private fun enterCsi() {
        params.clear(); currentParam = -1; privateMarker = 0.toChar(); intermediate = 0.toChar()
        state = State.CSI
    }

    private fun csi(c: Int) {
        val ch = c.toChar()
        when {
            ch in '0'..'9' -> currentParam = (if (currentParam < 0) 0 else currentParam).let { (it * 10 + (ch - '0')).coerceAtMost(99_999) }
            ch == ';' || ch == ':' -> { params += currentParam; currentParam = -1 }
            ch in "?>=<" && params.isEmpty() && currentParam < 0 -> privateMarker = ch
            c in 0x20..0x2F -> intermediate = ch
            c in 0x40..0x7E -> { params += currentParam; state = State.GROUND; dispatchCsi(ch) }
            c == 0x1B -> state = State.ESCAPE
            c < 0x20 -> ground(c) // C0-Steuerzeichen mitten in CSI werden ausgeführt
            else -> state = State.GROUND
        }
    }

    private fun p(i: Int, default: Int = 1): Int = params.getOrNull(i)?.takeIf { it > 0 } ?: default
    private fun p0(i: Int): Int = params.getOrNull(i)?.takeIf { it >= 0 } ?: 0

    private fun dispatchCsi(final: Char) {
        if (privateMarker == '?') {
            if (final == 'h' || final == 'l') setPrivateModes(final == 'h')
            return
        }
        if (privateMarker != 0.toChar()) {
            if (final == 'c' && privateMarker == '>') respond("\u001b[>0;0;0c")
            return
        }
        if (intermediate != 0.toChar()) return // z. B. DECSCUSR „CSI n SP q“
        wrapPending = false
        when (final) {
            '@' -> insertChars(p(0))
            'A' -> cursorRow = (cursorRow - p(0)).coerceAtLeast(if (cursorRow >= scrollTop) scrollTop else 0)
            'B', 'e' -> cursorRow = (cursorRow + p(0)).coerceAtMost(if (cursorRow <= scrollBottom) scrollBottom else rows - 1)
            'C', 'a' -> cursorCol = (cursorCol + p(0)).coerceAtMost(columns - 1)
            'D' -> cursorCol = (cursorCol - p(0)).coerceAtLeast(0)
            'E' -> { cursorRow = (cursorRow + p(0)).coerceAtMost(scrollBottom); cursorCol = 0 }
            'F' -> { cursorRow = (cursorRow - p(0)).coerceAtLeast(scrollTop); cursorCol = 0 }
            'G', '`' -> cursorCol = (p(0) - 1).coerceIn(0, columns - 1)
            'H', 'f' -> moveTo(p(0) - 1, p(1) - 1)
            'I' -> tab(p(0))
            'J' -> eraseDisplay(p0(0))
            'K' -> eraseLine(p0(0))
            'L' -> insertLines(p(0))
            'M' -> deleteLines(p(0))
            'P' -> deleteChars(p(0))
            'S' -> repeat(p(0)) { scrollUp(scrollTop, scrollBottom) }
            'T' -> repeat(p(0)) { scrollDown(scrollTop, scrollBottom) }
            'X' -> eraseChars(p(0))
            'Z' -> backTab(p(0))
            'b' -> { val last = if (cursorCol > 0) screen[cursorRow][cursorCol - 1].ch else ' '.code; repeat(p(0)) { print(last) } }
            'c' -> respond("\u001b[?1;2c")
            'd' -> moveTo(p(0) - 1, cursorCol, absoluteRow = true)
            'g' -> when (p0(0)) { 0 -> if (cursorCol < columns) tabStops[cursorCol] = false; 3 -> tabStops.fill(false) }
            'h', 'l' -> Unit // ANSI-Modi (IRM, LNM) nicht unterstützt
            'm' -> sgr()
            'n' -> when (p0(0)) {
                5 -> respond("\u001b[0n")
                6 -> respond("\u001b[${cursorRow + 1};${cursorCol + 1}R")
            }
            'r' -> {
                val top = p(0) - 1
                val bottom = p(1, rows) - 1
                if (top < bottom && bottom < rows) { scrollTop = top; scrollBottom = bottom; moveTo(0, 0) }
            }
            's' -> saveCursor()
            'u' -> restoreCursor()
            else -> Unit
        }
    }

    private fun setPrivateModes(enable: Boolean) {
        for (mode in params) when (mode) {
            1 -> applicationCursorKeys = enable
            6 -> { originMode = enable; moveTo(0, 0) }
            7 -> autoWrap = enable
            25 -> cursorVisible = enable
            47, 1047 -> switchScreen(enable, clear = mode == 1047)
            1048 -> if (enable) saveCursor() else restoreCursor()
            1049 -> { if (enable) saveCursor(); switchScreen(enable, clear = true); if (!enable) restoreCursor() }
            2004 -> bracketedPaste = enable
        }
    }

    private fun switchScreen(alternate: Boolean, clear: Boolean) {
        val target = if (alternate) altScreen else mainScreen
        if (target === screen) return
        screen = target
        if (alternate && clear) for (r in 0 until rows) screen[r] = blankLine()
    }

    private fun sgr() {
        var i = 0
        if (params.size == 1 && params[0] < 0) { style = CellStyle.DEFAULT; return }
        while (i < params.size) {
            val code = params[i].coerceAtLeast(0)
            when (code) {
                0 -> style = CellStyle.DEFAULT
                1 -> style = style.copy(bold = true)
                3 -> style = style.copy(italic = true)
                4 -> style = style.copy(underline = true)
                7 -> style = style.copy(inverse = true)
                22 -> style = style.copy(bold = false)
                23 -> style = style.copy(italic = false)
                24 -> style = style.copy(underline = false)
                27 -> style = style.copy(inverse = false)
                in 30..37 -> style = style.copy(foreground = TermColor.Indexed(code - 30))
                39 -> style = style.copy(foreground = TermColor.Default)
                in 40..47 -> style = style.copy(background = TermColor.Indexed(code - 40))
                49 -> style = style.copy(background = TermColor.Default)
                in 90..97 -> style = style.copy(foreground = TermColor.Indexed(code - 90 + 8))
                in 100..107 -> style = style.copy(background = TermColor.Indexed(code - 100 + 8))
                38, 48 -> {
                    val color = when (params.getOrNull(i + 1)) {
                        5 -> params.getOrNull(i + 2)?.takeIf { it in 0..255 }?.let { i += 2; TermColor.Indexed(it) }
                        2 -> {
                            val r = params.getOrNull(i + 2) ?: 0
                            val g = params.getOrNull(i + 3) ?: 0
                            val b = params.getOrNull(i + 4) ?: 0
                            i += 4
                            TermColor.Rgb(((r.coerceIn(0, 255)) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255))
                        }
                        else -> null
                    }
                    if (color != null) style = if (code == 38) style.copy(foreground = color) else style.copy(background = color)
                }
            }
            i++
        }
    }

    private fun finishOsc() {
        val text = osc.toString()
        val sep = text.indexOf(';')
        if (sep > 0) when (text.substring(0, sep)) {
            "0", "2" -> title = text.substring(sep + 1).take(256)
        }
    }

    private fun respond(text: String) = onResponse(text.toByteArray(Charsets.UTF_8))

    // --- Cursor und Bildlauf ---
    private fun moveTo(row: Int, col: Int, absoluteRow: Boolean = false) {
        val rowOffset = if (originMode && !absoluteRow) scrollTop else 0
        val maxRow = if (originMode && !absoluteRow) scrollBottom else rows - 1
        cursorRow = (row + rowOffset).coerceIn(0, maxRow)
        cursorCol = col.coerceIn(0, columns - 1)
        wrapPending = false
    }

    private fun lineFeed() {
        if (cursorRow == scrollBottom) scrollUp(scrollTop, scrollBottom)
        else if (cursorRow < rows - 1) cursorRow++
    }

    private fun reverseIndex() {
        if (cursorRow == scrollTop) scrollDown(scrollTop, scrollBottom) else if (cursorRow > 0) cursorRow--
    }

    private fun scrollUp(top: Int, bottom: Int) {
        val removed = screen[top]
        if (top == 0 && screen === mainScreen && scrollbackLimit > 0) {
            scrollback.addLast(removed)
            while (scrollback.size > scrollbackLimit) scrollback.removeFirst()
        }
        for (r in top until bottom) screen[r] = screen[r + 1]
        screen[bottom] = blankLine(style = style)
    }

    private fun scrollDown(top: Int, bottom: Int) {
        for (r in bottom downTo top + 1) screen[r] = screen[r - 1]
        screen[top] = blankLine(style = style)
    }

    private fun tab(n: Int) {
        repeat(n) {
            var c = cursorCol + 1
            while (c < columns && !tabStops[c]) c++
            cursorCol = c.coerceAtMost(columns - 1)
        }
    }

    private fun backTab(n: Int) {
        repeat(n) {
            var c = cursorCol - 1
            while (c > 0 && !tabStops[c]) c--
            cursorCol = c.coerceAtLeast(0)
        }
    }

    private fun saveCursor() { savedRow = cursorRow; savedCol = cursorCol; savedStyle = style }
    private fun restoreCursor() {
        cursorRow = savedRow.coerceIn(0, rows - 1); cursorCol = savedCol.coerceIn(0, columns - 1); style = savedStyle; wrapPending = false
    }

    // --- Löschen und Einfügen ---
    private fun clearCells(row: Int, from: Int, to: Int) {
        val line = screen[row]
        for (c in from.coerceAtLeast(0) until to.coerceAtMost(columns)) { line[c].ch = ' '.code; line[c].style = style.blankStyle() }
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> { clearCells(cursorRow, cursorCol, columns); for (r in cursorRow + 1 until rows) clearCells(r, 0, columns) }
            1 -> { for (r in 0 until cursorRow) clearCells(r, 0, columns); clearCells(cursorRow, 0, cursorCol + 1) }
            2 -> for (r in 0 until rows) clearCells(r, 0, columns)
            3 -> scrollback.clear()
        }
    }

    private fun eraseLine(mode: Int) = when (mode) {
        0 -> clearCells(cursorRow, cursorCol, columns)
        1 -> clearCells(cursorRow, 0, cursorCol + 1)
        else -> clearCells(cursorRow, 0, columns)
    }

    private fun eraseChars(n: Int) = clearCells(cursorRow, cursorCol, cursorCol + n)

    private fun insertChars(n: Int) {
        val line = screen[cursorRow]
        val count = n.coerceAtMost(columns - cursorCol)
        for (c in columns - 1 downTo cursorCol + count) { line[c].ch = line[c - count].ch; line[c].style = line[c - count].style }
        clearCells(cursorRow, cursorCol, cursorCol + count)
    }

    private fun deleteChars(n: Int) {
        val line = screen[cursorRow]
        val count = n.coerceAtMost(columns - cursorCol)
        for (c in cursorCol until columns - count) { line[c].ch = line[c + count].ch; line[c].style = line[c + count].style }
        clearCells(cursorRow, columns - count, columns)
    }

    private fun insertLines(n: Int) {
        if (cursorRow !in scrollTop..scrollBottom) return
        repeat(n.coerceAtMost(scrollBottom - cursorRow + 1)) { scrollDown(cursorRow, scrollBottom) }
        cursorCol = 0
    }

    private fun deleteLines(n: Int) {
        if (cursorRow !in scrollTop..scrollBottom) return
        repeat(n.coerceAtMost(scrollBottom - cursorRow + 1)) {
            for (r in cursorRow until scrollBottom) screen[r] = screen[r + 1]
            screen[scrollBottom] = blankLine(style = style)
        }
        cursorCol = 0
    }

    private fun reset() {
        style = CellStyle.DEFAULT
        mainScreen = Array(rows) { blankLine() }; altScreen = Array(rows) { blankLine() }; screen = mainScreen
        scrollback.clear(); cursorRow = 0; cursorCol = 0; scrollTop = 0; scrollBottom = rows - 1
        autoWrap = true; cursorVisible = true; originMode = false; applicationCursorKeys = false; bracketedPaste = false
        lineDrawingG0 = false; tabStops = BooleanArray(columns) { it % 8 == 0 }; wrapPending = false
    }

    /** Ändert die Größe; Inhalte bleiben oben links erhalten, überzählige Zeilen wandern in den Verlauf. */
    fun resize(newColumns: Int, newRows: Int) {
        require(newColumns in 1..TerminalSize.MAX_DIMENSION && newRows in 1..TerminalSize.MAX_DIMENSION)
        if (newColumns == columns && newRows == rows) return
        fun adapt(old: Array<Array<Cell>>, keepScrollback: Boolean): Array<Array<Cell>> {
            val lines = old.toMutableList()
            // Zeilen unterhalb des Cursors zuerst entfernen, dann oben (in den Verlauf).
            while (lines.size > newRows && lines.size - 1 > cursorRow) lines.removeAt(lines.size - 1)
            while (lines.size > newRows) {
                val removed = lines.removeAt(0)
                if (keepScrollback) scrollback.addLast(removed)
            }
            return Array(newRows) { r ->
                val src = lines.getOrNull(r)
                Array(newColumns) { c -> src?.getOrNull(c) ?: Cell() }
            }
        }
        val shift = (rows - newRows).coerceAtLeast(0).coerceAtMost((cursorRow - newRows + 1).coerceAtLeast(0))
        val wasAlt = screen === altScreen
        mainScreen = adapt(mainScreen, keepScrollback = true)
        altScreen = adapt(altScreen, keepScrollback = false)
        screen = if (wasAlt) altScreen else mainScreen
        columns = newColumns; rows = newRows
        cursorRow = (cursorRow - shift).coerceIn(0, rows - 1); cursorCol = cursorCol.coerceIn(0, columns - 1)
        scrollTop = 0; scrollBottom = rows - 1; wrapPending = false
        tabStops = BooleanArray(columns) { it % 8 == 0 }
        version++
    }

    /** Sichtbarer Bildschirm; [scrollOffset] > 0 blendet Zeilen aus dem Verlauf ein. */
    fun snapshot(scrollOffset: Int = 0): TerminalSnapshot {
        val offset = scrollOffset.coerceIn(0, if (screen === mainScreen) scrollback.size else 0)
        val lines = (0 until rows).map { r ->
            val virtual = r - offset
            val line = if (virtual >= 0) screen[virtual] else scrollback[scrollback.size + virtual]
            toRuns(line)
        }
        return TerminalSnapshot(columns, rows, lines, cursorRow + offset, cursorCol, cursorVisible && offset == 0, title)
    }

    /** Text des sichtbaren Bildschirms (für Tests und „Kopieren“). */
    fun screenText(): String = (0 until rows).joinToString("\n") { r -> lineText(screen[r]) }

    fun scrollbackText(): String = scrollback.joinToString("\n") { lineText(it) }

    private fun lineText(line: Array<Cell>) = buildString { line.forEach { appendCodePoint(it.ch) } }.trimEnd()

    private fun toRuns(line: Array<Cell>): List<StyledRun> {
        val runs = ArrayList<StyledRun>()
        val sb = StringBuilder()
        var current: CellStyle? = null
        for (cell in line) {
            if (cell.style != current && sb.isNotEmpty()) { runs += StyledRun(sb.toString(), current!!); sb.setLength(0) }
            current = cell.style
            sb.appendCodePoint(cell.ch)
        }
        if (sb.isNotEmpty()) runs += StyledRun(sb.toString(), current!!)
        return runs
    }

    private companion object {
        const val REPLACEMENT = 0xFFFD
        /** DEC Special Graphics für 0x5F..0x7E (Linien für htop, mc, dialog). */
        const val DEC_GRAPHICS = " ◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"
    }
}
