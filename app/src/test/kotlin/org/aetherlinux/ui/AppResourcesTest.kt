package org.aetherlinux.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppResourcesTest {
    @Test
    fun parsesMeminfoAndLimits() {
        val meminfo = "MemTotal:        7045120 kB\nSwapTotal:       3145724 kB\nSwapFree:              0 kB\n"
        assertEquals(3145724L * 1024, AppResources.meminfo(meminfo, "SwapTotal"))
        assertEquals(0L, AppResources.meminfo(meminfo, "SwapFree"))
        assertNull(AppResources.meminfo(meminfo, "Swap"))
        assertEquals(3145724L * 1024, AppResources(3145724L * 1024, 0).swapUsedBytes)
        assertNull(AppResources(swapTotalBytes = 1).swapUsedBytes)

        val limits = "Limit                     Soft Limit           Hard Limit           Units\n" +
            "Max processes             26432                26432                processes\n"
        assertEquals("26432", AppResources.nproc(limits))
        assertNull(AppResources.nproc("Max open files 1024 4096 files\n"))
    }
}
