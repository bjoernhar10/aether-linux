package org.aetherlinux.runtime.proot

import java.io.File
import kotlinx.coroutines.runBlocking
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.api.RuntimeAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProotCommandBuilderTest {
    @get:Rule val tmp = TemporaryFolder()

    private val config = ProotConfig(
        prootExecutable = File("/data/app/x/lib/arm64/libproot.so"),
        loaderExecutable = File("/data/app/x/lib/arm64/libproot-loader.so"),
        tmpDirectory = File("/data/data/org.aetherlinux/cache/proot-tmp"),
    )
    private val rootfs = File("/data/data/org.aetherlinux/files/instances/arch/rootfs")

    @Test
    fun buildsExpectedCommandLineForRoot() {
        val spec = ProotCommandBuilder.build(
            config, rootfs,
            GuestCommand(listOf("/usr/bin/uname", "-m"), environment = mapOf("LANG" to "de_DE.UTF-8")),
        )
        assertEquals(config.prootExecutable, spec.executable)
        assertEquals(
            listOf(
                "--rootfs=/data/data/org.aetherlinux/files/instances/arch/rootfs",
                "--root-id", "--link2symlink", "--sysvipc", "-L", "-p", "--kill-on-exit",
                "--bind=/dev", "--bind=/proc", "--bind=/sys",
                "--cwd=/root",
                "/usr/bin/env", "-i",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/bin:/usr/sbin",
                "TERM=xterm-256color", "LANG=de_DE.UTF-8", "TMPDIR=/tmp",
                "HOME=/root", "USER=root", "LOGNAME=root", "SHELL=/bin/bash",
                "/usr/bin/uname", "-m",
            ),
            spec.arguments,
        )
        assertEquals(config.loaderExecutable.path, spec.environment["PROOT_LOADER"])
        assertFalse("Android-Umgebung darf nicht vererbt werden", spec.inheritEnvironment)
    }

    @Test
    fun normalUserUsesChangeIdAndHome() {
        val alice = GuestUser("alice", 1000, 1000, "/home/alice")
        val args = ProotCommandBuilder.build(config, rootfs, GuestCommand.loginShell(alice)).arguments
        assertTrue("--change-id=1000:1000" in args)
        assertFalse("--root-id" in args)
        assertTrue("--cwd=/home/alice" in args)
        assertTrue("HOME=/home/alice" in args)
        assertEquals(listOf("/bin/bash", "--login"), args.takeLast(2))
    }

    @Test
    fun qemuOnlyWhenConfigured() {
        val args = ProotCommandBuilder.build(config.copy(qemuExecutable = File("/usr/bin/qemu-aarch64-static")), rootfs, GuestCommand(listOf("/bin/true"))).arguments
        assertTrue("--qemu=/usr/bin/qemu-aarch64-static" in args)
        assertFalse(ProotCommandBuilder.build(config, rootfs, GuestCommand(listOf("/bin/true"))).arguments.any { it.startsWith("--qemu") })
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

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidUserName() {
        GuestUser("Bad Name", 1000, 1000, "/home/x")
    }

    @Test
    fun reportsUnavailableWhenNotPackaged() = runBlocking {
        val availability = ProotRuntime(config).availability()
        assertTrue(availability is RuntimeAvailability.Unavailable)
    }

    @Test
    fun procFallbacksOnlyForUnreadableFiles() {
        val state = tmp.newFolder("state")
        val bindings = GuestBindings(state) { it != "/proc/stat" }
            .prepare(GuestBindings.HostFacts(cpuCount = 8, uptimeSeconds = 100, kernelRelease = "6.6.0"))
        val stat = bindings.single { it.guestPath == "/proc/stat" }
        assertTrue(File(stat.hostPath).readText().lines().count { it.startsWith("cpu") } == 9)
        assertFalse(bindings.any { it.guestPath == "/proc/loadavg" })
        assertTrue(bindings.any { it.guestPath == "/dev/shm" && File(it.hostPath).isDirectory })
    }

    @Test
    fun loopbackBindAddsProotExtensionOption() {
        val spec = ProotRuntime(config).withLoopbackBind(true).prepare(rootfs, GuestCommand(listOf("/usr/bin/true")))
        val args = spec.arguments
        assertEquals(1, args.count { it == "--loopback-bind" })
        // Option steht vor dem Gast-Befehl (wird von PRoot, nicht vom Gast ausgewertet).
        assert(args.indexOf("--loopback-bind") < args.indexOf("/usr/bin/env"))
        assertEquals(0, ProotCommandBuilder.build(config, rootfs, GuestCommand(listOf("/usr/bin/true"))).arguments.count { it == "--loopback-bind" })
    }

    @Test
    fun environmentNamesThatEnvCouldMisreadAreRejected() {
        for (key in listOf("-S", "A=B", "", "1ABC", "A B", "--chdir")) {
            val command = GuestCommand(listOf("/usr/bin/true"), environment = mapOf(key to "x"))
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { ProotCommandBuilder.build(config, rootfs, command) }
        }
        val nul = GuestCommand(listOf("/usr/bin/true"), environment = mapOf("OK" to "a\u0000b"))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { ProotCommandBuilder.build(config, rootfs, nul) }
        val ok = GuestCommand(listOf("/usr/bin/true"), environment = mapOf("https_proxy" to "http://x:1", "_A1" to "v=w"))
        assertTrue(ProotCommandBuilder.build(config, rootfs, ok).arguments.contains("_A1=v=w"))
    }

    @Test
    fun guestProgramContainingEqualsIsRejected() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            ProotCommandBuilder.build(config, rootfs, GuestCommand(listOf("EVIL=1", "/bin/sh")))
        }
    }
}
