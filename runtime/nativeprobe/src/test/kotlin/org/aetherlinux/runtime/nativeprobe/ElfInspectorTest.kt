package org.aetherlinux.runtime.nativeprobe

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElfInspectorTest {
    private fun header(cls: Int, data: Int, type: Int, machine: Int): ByteArray {
        val b = ByteArray(64)
        b[0] = 0x7f; b[1] = 'E'.code.toByte(); b[2] = 'L'.code.toByte(); b[3] = 'F'.code.toByte()
        b[4] = cls.toByte(); b[5] = data.toByte()
        b[16] = (type and 0xff).toByte(); b[17] = (type shr 8).toByte()
        b[18] = (machine and 0xff).toByte(); b[19] = (machine shr 8).toByte()
        return b
    }

    @Test
    fun parsesAarch64Pie() {
        val h = ElfInspector.parse(header(2, 1, ElfHeader.ET_DYN, ElfHeader.EM_AARCH64))!!
        assertTrue(h.is64Bit && h.isLittleEndian && h.isAarch64 && h.isPositionIndependent)
    }

    @Test
    fun rejectsNonElf() {
        assertNull(ElfInspector.parse("#!/bin/sh\necho hi\n".toByteArray()))
        assertNull(ElfInspector.parse(ByteArray(4)))
    }

    @Test
    fun readsHostBinary() {
        // Plausibilitätstest gegen ein echtes ELF auf dem Entwicklungsrechner.
        val sh = File("/bin/sh").canonicalFile
        val h = ElfInspector.read(sh)
        assertNotNull(h)
        assertTrue(h!!.is64Bit)
    }

    @Test
    fun missingFileGivesNull() {
        assertNull(ElfInspector.read(File("/nonexistent/x")))
        assertEquals(null, ElfInspector.read(File("/")))
    }
}
