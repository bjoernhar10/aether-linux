package org.aetherlinux.engine.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TerminalLogTest {
    @Test
    fun terminalContentNeverReachesTheLog() {
        val osc = TerminalLog.redact("OSC Manipulate selection, invalid string 'geheimesPasswort123'")
        assertFalse(osc.contains("geheim"))
        val dcs = TerminalLog.redact("Unrecognized device control string: \u001bPq#0;2;secret")
        assertEquals("Unrecognized device control string … (Inhalt unterdrückt)", dcs)
        assertFalse(TerminalLog.redact("Got DECRQM for unrecognized private DEC mode=4711").contains("4711"))
    }

    @Test
    fun fixedMessagesStayReadable() {
        assertEquals("SGR unknown code 38", TerminalLog.redact("SGR unknown code 38"))
        assertEquals("", TerminalLog.redact(null))
        assertFalse(TerminalLog.redact("x".repeat(500)).length > 120)
    }
}
