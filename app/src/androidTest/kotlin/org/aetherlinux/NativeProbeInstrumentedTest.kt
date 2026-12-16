package org.aetherlinux

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gate G1 (ROADMAP): läuft nur auf einem echten ARM64-Gerät bzw. Emulator.
 * Prüft, dass libaetherprobe.so korrekt paketiert ist, aus nativeLibraryDir
 * gestartet werden kann und die erwartete W^X-Politik meldet.
 */
@RunWith(AndroidJUnit4::class)
class NativeProbeInstrumentedTest {
    private val container =
        (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AetherApplication).container

    @Test
    fun probeIsPackagedAndExecutable() = runBlocking {
        val run = container.probeExecutor.run()
        assertTrue(run.packaging.checks.toString(), run.packaging.passed)
        assertTrue("execve from nativeLibraryDir must work", run.executionWorks)
        val report = run.report!!
        assertEquals("aarch64", report.valueOf("arch"))
        assertEquals("denied", report.valueOf("wx_execve_writable"))
        assertTrue(report.isOk("wx_mmap_exec_writable"))
    }
}
