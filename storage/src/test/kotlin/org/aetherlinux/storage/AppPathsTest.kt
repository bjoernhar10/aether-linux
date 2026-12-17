package org.aetherlinux.storage

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class AppPathsTest {
    private val paths = AppPaths(File("/data/f"), File("/data/c"), File("/data/app/lib/arm64"))

    @Test
    fun derivesInstanceDirectories() {
        assertEquals(File("/data/f/instances/arch/rootfs"), paths.rootfsDir("arch"))
        assertEquals(File("/data/c/proot-tmp"), paths.prootTmpDir)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTraversalInInstanceId() {
        paths.instanceDir("../evil")
    }

    @Test
    fun nativeExecutablesLiveInNativeLibraryDir() {
        assertEquals(File("/data/app/lib/arm64/libaetherprobe.so"), paths.nativeExecutable("libaetherprobe.so"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonLibraryNames() {
        paths.nativeExecutable("proot")
    }

    @Test
    fun displayDirIsShortStableAndDistinct() {
        val android = AppPaths(java.io.File("/data/user/0/org.aetherlinux/files"), java.io.File("/c"), java.io.File("/n"))
        val id = "a".repeat(40)
        val dir = android.displayDir(id)
        org.junit.Assert.assertEquals(dir, android.displayDir(id))
        org.junit.Assert.assertNotEquals(dir, android.displayDir("b"))
        // Längster Socket-Pfad der Sitzung muss in sun_path (108 Byte inkl. NUL) passen.
        org.junit.Assert.assertTrue(java.io.File(dir, "xdg/" + "x".repeat(32)).path.length < 108)
    }
}
