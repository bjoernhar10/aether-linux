package org.aetherlinux.runtime.proot

import java.io.File
import kotlinx.coroutines.runBlocking
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.RuntimeAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProotCommandBuilderTest {
    private val config = ProotConfig(
        prootExecutable = File("/data/app/x/lib/arm64/libproot.so"),
        loaderExecutable = File("/data/app/x/lib/arm64/libproot-loader.so"),
        tmpDirectory = File("/data/data/org.aetherlinux/cache/proot-tmp"),
    )

    @Test
    fun buildsExpectedCommandLine() {
        val spec = ProotCommandBuilder.build(
            config,
            File("/data/data/org.aetherlinux/files/instances/arch/rootfs"),
            GuestCommand(listOf("/usr/bin/uname", "-m"), environment = mapOf("LANG" to "de_DE.UTF-8")),
        )
        assertEquals(config.prootExecutable, spec.executable)
        assertEquals(
            listOf(
                "--rootfs=/data/data/org.aetherlinux/files/instances/arch/rootfs",
                "--root-id", "--link2symlink", "--sysvipc", "--kill-on-exit",
                "--bind=/dev", "--bind=/proc", "--bind=/sys",
                "--cwd=/root",
                "/usr/bin/env", "-i",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/bin:/usr/sbin",
                "HOME=/root", "TERM=xterm-256color", "LANG=de_DE.UTF-8", "TMPDIR=/tmp",
                "/usr/bin/uname", "-m",
            ),
            spec.arguments,
        )
        assertEquals(config.loaderExecutable.path, spec.environment["PROOT_LOADER"])
        assertFalse("Android-Umgebung darf nicht vererbt werden", spec.inheritEnvironment)
    }

    @Test
    fun bindingWithDifferentGuestPath() {
        assertEquals("/a:/b", Binding("/a", "/b").toArgument())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsColonInBinding() {
        Binding("/sdcard/a:b")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRelativeBinding() {
        Binding("relative")
    }

    @Test
    fun reportsUnavailableWhenNotPackaged() = runBlocking {
        val availability = ProotRuntime(config).availability()
        assertTrue(availability is RuntimeAvailability.Unavailable)
    }
}
