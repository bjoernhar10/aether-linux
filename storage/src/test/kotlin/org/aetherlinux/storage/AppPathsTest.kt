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
}
