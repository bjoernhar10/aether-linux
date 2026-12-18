package org.aetherlinux.runtime.gpu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuParsingTest {
    @Test
    fun `parses gpuinfo values and skips list lines`() {
        val r = GpuReport.parse(
            listOf(
                "AETHER_GPUINFO=1", "PROP_ro.soc.model=MT6899", "GL_RENDERER=Mali-G720-Immortalis MC12",
                "GL_EXTENSIONS_COUNT=2", "  GL_EXT_a=b", "  GL_OES_c", "GLES_RENDER_TEST=ok (Pixel 255,128,64,255)",
                "VULKAN_DEVICE_0=Mali-G720", "AETHER_GPUINFO_DONE=1",
            ),
        )!!
        assertEquals("Mali-G720-Immortalis MC12", r.glRenderer)
        assertTrue(r.renderTestOk)
        assertTrue(r.complete)
        assertFalse(r.values.containsKey("  GL_EXT_a"))
        assertEquals("MT6899", r.values["PROP_ro.soc.model"])
    }

    @Test
    fun `no marker means no report`() {
        assertNull(GpuReport.parse(listOf("GL_RENDERER=x")))
    }

    private fun gltest(virglRenderer: String, virglMs: String, llvmMs: String, virglResult: String = "ok (Pixel 255,128,64,255)") =
        GlSelfTest.parse(
            listOf(
                "GLTEST_BUILD=ok",
                "VIRGL GLTEST_RENDERER=$virglRenderer", "VIRGL GLTEST_MS_PER_FRAME=$virglMs", "VIRGL GLTEST=$virglResult",
                "LLVMPIPE GLTEST_RENDERER=llvmpipe (LLVM 23.1.7, 128 bits)", "LLVMPIPE GLTEST_MS_PER_FRAME=$llvmMs",
                "LLVMPIPE GLTEST=ok (Pixel 255,128,64,255)",
            ),
        )

    @Test
    fun `virgl on a hardware driver that renders correctly counts`() {
        val t = gltest("virgl (Mali-G720-Immortalis MC12)", "3.5", "40.0")
        assertTrue(t.hardwareWorks)
        assertTrue(t.hardwareFaster)
    }

    @Test
    fun `virgl on a software host renderer is not hardware acceleration`() {
        assertFalse(gltest("virgl (LLVMPIPE (LLVM 20.1.2, 256 bits))", "3.5", "40.0").hardwareWorks)
    }

    @Test
    fun `wrong pixels or a slower result are rejected`() {
        assertFalse(gltest("virgl (Mali-G720)", "3.5", "40.0", "falsches Ergebnis (Pixel 0,0,0,0)").hardwareWorks)
        val slow = gltest("virgl (Mali-G720)", "80.0", "40.0")
        assertTrue(slow.hardwareWorks)
        assertFalse(slow.hardwareFaster)
    }
}
