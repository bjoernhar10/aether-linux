package org.aetherlinux.engine.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalEmulatorTest {
    private val responses = ArrayList<String>()
    private fun emu(cols: Int = 10, rows: Int = 3) = TerminalEmulator(cols, rows) { responses += String(it) }

    @Test
    fun printsAndWrapsText() {
        val t = emu(5, 3)
        t.feed("hello world")
        assertEquals("hello\n worl\nd", t.screenText())
    }

    @Test
    fun crLfAndScrollIntoScrollback() {
        val t = emu(5, 2)
        t.feed("a\r\nb\r\nc\r\n")
        assertEquals("c\n", t.screenText())
        assertEquals("a\nb", t.scrollbackText())
    }

    @Test
    fun cursorPositioningAndErase() {
        val t = emu(6, 3)
        t.feed("xxxxxx\r\nyyyyyy\u001b[1;3H\u001b[K\u001b[3;1Hzz\u001b[2;2H\u001b[1K")
        assertEquals("xx\n  yyyy\nzz", t.screenText())
        t.feed("\u001b[2J")
        assertEquals("\n\n", t.screenText())
    }

    @Test
    fun sgrColorsAndRuns() {
        val t = emu(8, 1)
        t.feed("\u001b[1;31mab\u001b[0m\u001b[38;5;200mc\u001b[48;2;1;2;3md")
        val runs = t.snapshot().lines[0]
        assertEquals(StyledRun("ab", CellStyle(foreground = TermColor.Indexed(1), bold = true)), runs[0])
        assertEquals(TermColor.Indexed(200), runs[1].style.foreground)
        assertEquals(TermColor.Rgb(0x010203), runs[2].style.background)
    }

    @Test
    fun utf8SplitAcrossFeeds() {
        val t = emu(5, 1)
        val bytes = "äö€".toByteArray()
        bytes.forEach { t.feed(byteArrayOf(it)) }
        assertEquals("äö€", t.screenText())
    }

    @Test
    fun alternateScreenRestoresMainScreen() {
        val t = emu(5, 2)
        t.feed("main\u001b[?1049h")
        assertEquals("\n", t.screenText())
        t.feed("alt\u001b[?1049l")
        assertEquals("main\n", t.screenText())
    }

    @Test
    fun answersCursorPositionAndDeviceAttributes() {
        val t = emu(10, 5)
        t.feed("ab\r\nc\u001b[6n\u001b[c")
        assertEquals(listOf("\u001b[2;2R", "\u001b[?1;2c"), responses)
    }

    @Test
    fun scrollRegionAndLineOperations() {
        val t = emu(3, 4)
        t.feed("1\r\n2\r\n3\r\n4\u001b[2;3r\u001b[2;1H\u001b[L")
        assertEquals("1\n\n2\n4", t.screenText())
        t.feed("\u001b[M")
        assertEquals("1\n2\n\n4", t.screenText())
    }

    @Test
    fun insertDeleteCharacters() {
        val t = emu(6, 1)
        t.feed("abcdef\u001b[1;2H\u001b[2P")
        assertEquals("adef", t.screenText())
        t.feed("\u001b[2@")
        assertEquals("a  def", t.screenText())
    }

    @Test
    fun modesAreTracked() {
        val t = emu()
        t.feed("\u001b[?1h\u001b[?2004h\u001b[?25l\u001b]0;Titel\u0007")
        assertTrue(t.applicationCursorKeys)
        assertTrue(t.bracketedPaste)
        assertFalse(t.snapshot().cursorVisible)
        assertEquals("Titel", t.snapshot().title)
    }

    @Test
    fun decLineDrawing() {
        val t = emu(3, 1)
        t.feed("\u001b(0lqk\u001b(B")
        assertEquals("┌─┐", t.screenText())
    }

    @Test
    fun resizeKeepsCursorLineVisible() {
        val t = emu(5, 4)
        t.feed("a\r\nb\r\nc\r\nd")
        t.resize(3, 2)
        assertEquals("c\nd", t.screenText())
        assertEquals(1, t.snapshot().cursorRow)
    }

    @Test
    fun keyEncoding() {
        assertEquals("\u001b[A", String(KeyEncoder.encode(TerminalKey.UP, applicationCursorKeys = false)))
        assertEquals("\u001bOA", String(KeyEncoder.encode(TerminalKey.UP, applicationCursorKeys = true)))
        assertEquals("\u001b[1;5C", String(KeyEncoder.encode(TerminalKey.RIGHT, false, ctrl = true)))
        assertEquals(listOf<Byte>(3), KeyEncoder.encodeChar('c'.code, ctrl = true).toList())
        assertEquals("\u001b[200~a\rb\u001b[201~", String(KeyEncoder.paste("a\nb", bracketed = true)))
    }
}
