package org.aetherlinux.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ByteSizeTest {
    @Test
    fun formatsUnits() {
        assertEquals("512 B", ByteSize.format(512))
        assertEquals("1.0 KiB", ByteSize.format(1024))
        assertEquals("1.5 MiB", ByteSize.format(ByteSize.MIB * 3 / 2))
        assertEquals("16.0 GiB", ByteSize.format(ByteSize.GIB * 16))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegative() {
        ByteSize.format(-1)
    }
}
