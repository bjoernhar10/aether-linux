package org.aetherlinux.runtime.process

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InstanceProcessesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Gefälschtes `/proc` für deterministische Tests. */
    private inner class FakeProc {
        val root: File = tmp.newFolder("proc")
        val alive = LinkedHashMap<Int, String>()

        fun add(pid: Int, ppid: Int, name: String, cmd: List<String>, start: Long = pid * 10L, pss: Long? = null, rss: Long = 100, maps: String = "", state: String = "S", utime: Long = 0, stime: Long = 0, env: List<String> = emptyList()) {
            val d = File(root, "$pid").apply { mkdirs() }
            File(d, "environ").writeBytes(env.joinToString("\u0000", postfix = "\u0000").toByteArray())
            File(d, "stat").writeText("$pid ($name) $state $ppid 1 1 0 -1 0 0 0 0 0 $utime $stime 0 0 20 0 1 0 $start 1000 10")
            File(d, "cmdline").writeBytes(cmd.joinToString("\u0000", postfix = "\u0000").toByteArray())
            File(d, "status").writeText("Name:\t$name\nVmRSS:\t   $rss kB\n")
            if (pss != null) File(d, "smaps_rollup").writeText("00400000-ffff ---p 00000000 00:00 0 [rollup]\nRss: 1 kB\nPss:   $pss kB\n")
            File(d, "maps").writeText(maps)
            alive[pid] = name
        }

        fun remove(pid: Int) {
            File(root, "$pid").deleteRecursively()
            alive.remove(pid)
        }
    }

    private val rootfs = "/data/files/instances/arch/rootfs"

    @Test
    fun findsTracersDescendantsAndOrphanedDaemons() {
        val proc = FakeProc()
        proc.add(1, 0, "init", listOf("/init"))
        proc.add(100, 1, "app", listOf("org.aetherlinux"))
        proc.add(200, 100, "libproot.so", listOf("/data/app/lib/arm64/libproot.so", "--rootfs=$rootfs", "--kill-on-exit", "/bin/bash"), pss = 2_000)
        proc.add(201, 200, "bash", listOf("/bin/bash"), pss = 3_000)
        proc.add(202, 201, "vim", listOf("vim"), rss = 500) // kein smaps_rollup → RSS
        // Daemon, der sich gelöst hat: hängt an init, erkennbar an seinen Mappings
        proc.add(300, 1, "dbus-daemon", listOf("dbus-daemon", "--fork"), pss = 1_000, maps = "7f00-7f10 r-xp 0 fd:00 1 $rootfs/usr/lib/libc.so.6\n")
        // andere Instanz – darf nicht erfasst werden
        proc.add(400, 100, "libproot.so", listOf("/x/libproot.so", "--rootfs=/data/files/instances/arch-2/rootfs", "/bin/sh"))
        proc.add(401, 400, "sh", listOf("/bin/sh"), maps = "7f00 r-xp 0 0 0 /data/files/instances/arch-2/rootfs/usr/lib/libc.so.6\n")

        val usage = InstanceProcesses(proc.root, selfPid = 100, signal = { _, _ -> }).scan(File(rootfs))
        assertEquals(listOf(200, 201, 202, 300), usage.processes.map { it.pid })
        assertEquals(3, usage.count)
        assertTrue(usage.processes.single { it.pid == 200 }.isTracer)
        assertEquals((2_000L + 3_000 + 500 + 1_000) * 1024, usage.memoryBytes)
        assertFalse(usage.processes.single { it.pid == 202 }.memoryIsPss)
    }

    @Test
    fun classifiesDesktopSessionAndOrphansAndTerminatesOnlyDesktop() {
        val proc = FakeProc()
        val libs = "7f00 r-xp 0 0 0 $rootfs/usr/lib/libc.so.6\n"
        proc.add(200, 1, "libproot.so", listOf("libproot.so", "--rootfs=$rootfs", "--bind=/data/x/display:/run/aether-display", "/usr/local/bin/aether-desktop", "session"))
        proc.add(201, 200, "kwin_wayland", listOf("kwin_wayland"))
        proc.add(300, 1, "libproot.so", listOf("libproot.so", "--rootfs=$rootfs", "/bin/bash"))
        proc.add(301, 300, "bash", listOf("/bin/bash"))
        // Gelöst von der Desktop-Sitzung (geerbte Umgebung) bzw. von einem beendeten Terminal
        proc.add(400, 1, "at-spi-bus-launcher", listOf("at-spi-bus-launcher"), maps = libs, env = listOf("HOME=/home/aether", "AETHER_DISPLAY_DIR=/run/aether-display"))
        proc.add(500, 1, "sleep", listOf("sleep", "1000"), maps = libs)
        val sent = ArrayList<Int>()
        val p = InstanceProcesses(proc.root, signal = { pid, _ -> sent += pid; proc.remove(pid) }, sleep = {})

        val roles = p.scan(File(rootfs)).processes.associate { it.pid to it.role }
        assertEquals(
            mapOf(
                200 to InstanceProcesses.Role.DESKTOP, 201 to InstanceProcesses.Role.DESKTOP,
                300 to InstanceProcesses.Role.SESSION, 301 to InstanceProcesses.Role.SESSION,
                400 to InstanceProcesses.Role.DESKTOP, 500 to InstanceProcesses.Role.ORPHAN,
            ),
            roles,
        )
        val result = p.terminate(File(rootfs), which = { it.role == InstanceProcesses.Role.DESKTOP })
        assertTrue(result.success)
        assertEquals(setOf(201, 400, 200), sent.toSet())
        assertEquals(listOf(300, 301, 500), p.scan(File(rootfs)).processes.map { it.pid })
    }

    @Test
    fun terminateSendsTermThenKillAndRespectsPidReuse() {
        val proc = FakeProc()
        proc.add(200, 1, "proot", listOf("proot", "--rootfs=$rootfs", "sh"))
        proc.add(201, 200, "sh", listOf("sh"))
        proc.add(202, 201, "stubborn", listOf("stubborn"))
        val sent = ArrayList<Pair<Int, Int>>()
        var now = 0L
        val p = InstanceProcesses(
            proc.root,
            signal = { pid, sig ->
                sent += pid to sig
                when {
                    sig == InstanceProcesses.SIGTERM && pid == 201 -> proc.remove(201)
                    sig == InstanceProcesses.SIGKILL -> proc.remove(pid)
                }
            },
            sleep = { now += it },
            clock = { now },
        )
        val result = p.terminate(File(rootfs), graceMillis = 1_000)
        assertTrue(result.success)
        // TERM nur an Gastprogramme, KILL an Übriggebliebene (stubborn + Tracer)
        assertEquals(listOf(201 to 15, 202 to 15, 202 to 9, 200 to 9), sent)
        assertEquals(2, result.killed)
    }

    @Test
    fun doesNotSignalReusedPid() {
        val proc = FakeProc()
        proc.add(200, 1, "proot", listOf("proot", "--rootfs=$rootfs", "sh"), start = 1)
        val sent = ArrayList<Int>()
        var now = 0L
        val p = InstanceProcesses(
            proc.root,
            signal = { pid, _ ->
                sent += pid
                // Prozess endet, PID wird sofort von einem fremden Prozess mit anderer Startzeit belegt
                proc.remove(pid)
                proc.add(pid, 1, "other", listOf("other"), start = 999)
            },
            sleep = { now += it },
            clock = { now },
        )
        val result = p.terminate(File(rootfs), graceMillis = 300, killWaitMillis = 300)
        assertEquals(listOf(200), sent)
        assertTrue(result.success)
    }

    @Test
    fun realProcessesInRootfsAreFoundAndTerminated() {
        val root = tmp.newFolder("rootfs")
        val proc = ProcessBuilder("sh", "-c", "sleep 30 & sleep 30; wait").directory(root).start()
        try {
            Thread.sleep(300)
            val p = InstanceProcesses(signal = { pid, sig -> ProcessBuilder("kill", "-$sig", "$pid").start().waitFor() })
            val usage = p.scan(root)
            assertTrue("found: ${usage.processes}", usage.processes.count { it.name == "sleep" } >= 2)
            assertTrue(usage.memoryBytes > 0)
            val result = p.terminate(root, graceMillis = 3_000)
            assertTrue("remaining: ${result.remaining}", result.success)
            assertTrue(proc.waitFor(5, TimeUnit.SECONDS))
            assertFalse(p.scan(root).isRunning)
        } finally {
            proc.destroyForcibly()
        }
        assertTrue(Files.isDirectory(root.toPath()))
    }

    @Test
    fun cpuTicksAndPercent() {
        val proc = FakeProc()
        proc.add(100, 1, "proot", listOf("/data/app/lib/libproot.so", "--rootfs=$rootfs", "/bin/bash"), utime = 30, stime = 20)
        proc.add(101, 100, "bash", listOf("/bin/bash"), utime = 5, stime = 5)
        val usage = InstanceProcesses(proc.root, selfPid = 1, signal = { _, _ -> }).scan(File(rootfs), withMemory = false)
        assertEquals(60L, usage.cpuTicks)
        // 50 Ticks in 1 s bei 100 Ticks/s = halber Kern
        assertEquals(50, InstanceProcesses.cpuPercent(0, 0, 50, 1_000, 100))
        assertEquals(250, InstanceProcesses.cpuPercent(100, 0, 600, 2_000, 100))
        assertEquals(null, InstanceProcesses.cpuPercent(10, 0, 5, 1_000, 100))
        assertEquals(null, InstanceProcesses.cpuPercent(0, 1_000, 5, 1_000, 100))
    }
}
