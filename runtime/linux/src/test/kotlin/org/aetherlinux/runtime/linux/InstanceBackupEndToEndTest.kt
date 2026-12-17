package org.aetherlinux.runtime.linux

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.aetherlinux.backup.BackupInstanceInfo
import org.aetherlinux.backup.BackupReader
import org.aetherlinux.backup.BackupWriter
import org.aetherlinux.backup.RootfsSwap
import org.aetherlinux.core.DefaultDispatcherProvider
import org.aetherlinux.rootfs.Distributions
import org.aetherlinux.rootfs.FileTrees
import org.aetherlinux.rootfs.InstalledSystem
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.process.InstanceProcesses
import org.aetherlinux.runtime.process.JvmProcessRunner
import org.aetherlinux.runtime.proot.Binding
import org.aetherlinux.runtime.proot.GuestBindings
import org.aetherlinux.runtime.proot.ProotConfig
import org.aetherlinux.runtime.proot.ProotRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Ende-zu-Ende-Test der Instanzverwaltung gegen das echte RootFS aus
 * [ArchEndToEndTest] (nur mit `-Paether.e2e.dir`, siehe tools/runtime-e2e):
 *
 * 1. Distribution/Architektur werden aus dem RootFS erkannt.
 * 2. Prozesse der Instanz (PRoot + Gast, inkl. eines per Doppel-fork
 *    gelösten Daemons) werden gefunden, ihr Speicher gemessen und sie werden
 *    kontrolliert beendet.
 * 3. Sicherung des kompletten RootFS → Prüfung → Wiederherstellung in ein
 *    zweites Verzeichnis; der Baum ist identisch (Typ, Rechte, Größe,
 *    Zeitstempel, Symlink-Ziele, SHA-256 des Inhalts), und die
 *    wiederhergestellte Instanz startet und funktioniert.
 */
class InstanceBackupEndToEndTest {
    private val dir = System.getProperty("aether.e2e.dir")
    private val report = StringBuilder()

    private fun log(line: String) {
        println(line)
        report.append(line).append('\n')
        File(dir, "instance-report.md").writeText(report.toString())
    }

    @Test
    fun lifecycleAndBackupOnRealRootfs() = runBlocking {
        assumeTrue("E2E nur mit -Paether.e2e.dir", dir != null)
        val base = File(dir!!).absoluteFile
        val rootfs = File(base, "instance/rootfs")
        assumeTrue("RootFS fehlt – zuerst ArchEndToEndTest ausführen", File(rootfs, ".aether-installed").isFile)
        log("# Aether Linux – Instanzverwaltung und Sicherung (Host-E2E)\n")
        log("- Start: ${java.time.Instant.now()}")

        // 1. Distribution und Architektur
        val system = InstalledSystem.inspect(org.aetherlinux.rootfs.GuestFiles(rootfs))
        log("- Erkannt: ${system.title}, Distribution ${system.distribution?.id}, Architektur ${system.architecture}")
        assertEquals(Distributions.ARCH_LINUX_ARM, system.distribution)
        assertEquals("aarch64", system.architecture)

        // 2. Prozesse finden, messen, beenden
        log("\n## Prozesse\n")
        val env = environment(base, rootfs)
        val processes = InstanceProcesses(
            selfPid = ProcessHandle.current().pid().toInt(),
            signal = { pid, sig -> ProcessBuilder("kill", "-$sig", "$pid").start().waitFor() },
        )
        assertFalse("vor dem Test darf nichts laufen", processes.scan(rootfs).isRunning)
        val job = async(Dispatchers.IO) {
            // Vordergrund-sleep plus ein per setsid gelöster Daemon (hängt danach nicht mehr am Elternprozess)
            env.run(GuestCommand.script("setsid sleep 600 < /dev/null > /dev/null 2>&1 & sleep 600"), 20.minutes)
        }
        var usage = processes.scan(rootfs)
        withTimeout(60_000) {
            while (usage.count < 2) {
                delay(500)
                usage = processes.scan(rootfs)
            }
        }
        log("- gefunden: ${usage.processes.size} Prozesse (${usage.count} Gast), ${usage.memoryBytes / 1024} KiB " +
            (if (usage.processes.all { it.memoryIsPss }) "PSS" else "PSS/RSS"))
        usage.processes.forEach { log("  - ${it.pid} ${if (it.isTracer) "[PRoot]" else ""} ${it.command.take(100)}") }
        assertTrue(usage.memoryBytes > 0)
        val t0 = System.currentTimeMillis()
        val result = processes.terminate(rootfs, graceMillis = 5_000)
        log("- beendet in ${System.currentTimeMillis() - t0} ms: ${result.terminated} Prozesse, davon ${result.killed} per SIGKILL; übrig: ${result.remaining.size}")
        assertTrue("übrig: ${result.remaining}", result.success)
        job.await()
        assertFalse(processes.scan(rootfs).isRunning)

        // 3. Sicherung → Prüfung → Wiederherstellung
        log("\n## Sicherung\n")
        val archive = File(base, "instance-backup.aether-backup.tar.gz")
        val restoreBase = File(base, "restored").apply { FileTrees.delete(toPath()); mkdirs() }
        try {
            val info = BackupInstanceInfo("arch", "Arch E2E", "archlinuxarm-aarch64", 0, "aether", distribution = "archlinuxarm", architecture = "aarch64")
            var t = System.currentTimeMillis()
            val written = archive.outputStream().use { BackupWriter().write(rootfs.toPath(), info, "e2e", System.currentTimeMillis(), it) }
            val writeMs = System.currentTimeMillis() - t
            log("- geschrieben: ${written.manifest.entries} Einträge, ${written.manifest.contentBytes / MIB} MiB Inhalt → " +
                "${archive.length() / MIB} MiB Archiv in ${writeMs / 1000} s; übersprungen (Sockets/FIFOs): ${written.manifest.skippedSpecial}")
            log("- SHA-256: ${written.integrity.digest}")

            t = System.currentTimeMillis()
            val verified = archive.inputStream().use { BackupReader().verify(it) }
            log("- Prüfung in ${(System.currentTimeMillis() - t) / 1000} s: in Ordnung")
            assertEquals(written.integrity, verified.integrity)

            val target = File(restoreBase, "rootfs").toPath()
            val staging = RootfsSwap.stagingFor(target)
            t = System.currentTimeMillis()
            val restored = archive.inputStream().use { BackupReader().restore(it, staging) }
            RootfsSwap.commit(staging, target)
            log("- wiederhergestellt in ${(System.currentTimeMillis() - t) / 1000} s; verworfene Symlinks: ${restored.rejectedSymlinks.size}, " +
                "nicht anwendbare Sonderbits: ${restored.droppedSpecialBits}")
            restored.rejectedSymlinks.take(10).forEach { log("  - $it") }

            t = System.currentTimeMillis()
            val diff = compareTrees(rootfs.toPath(), target, restored.rejectedSymlinks.map { it.substringBefore(" -> ").removePrefix("/") }.toSet())
            log("- Vergleich Original ↔ Wiederherstellung (${(System.currentTimeMillis() - t) / 1000} s): ${diff.compared} Einträge, ${diff.differences.size} Abweichungen")
            diff.differences.take(20).forEach { log("  - $it") }
            assertTrue(diff.differences.take(20).joinToString("\n"), diff.differences.isEmpty())

            // Wiederhergestellte Instanz starten
            log("\n## Wiederhergestellte Instanz\n")
            val restoredEnv = environment(restoreBase, target.toFile())
            for (cmd in listOf("cat /etc/os-release | head -2", "pacman -Q | wc -l", "id aether", "stat -c '%A %n' /usr/bin/sudo /etc/shadow /tmp", "su aether -c 'touch ~/restored-ok && ls -l ~/restored-ok'")) {
                val r = restoredEnv.run(GuestCommand.script(cmd), 10.minutes)
                log("### `$cmd` (exit ${r.exitCode})\n```\n${(r.stdout + r.stderr).joinToString("\n")}\n```")
                assertTrue(cmd, r.succeeded)
            }
        } finally {
            FileTrees.delete(restoreBase.toPath())
            archive.delete()
        }
        log("\n- Ende: ${java.time.Instant.now()}")
    }

    private class Diff(val compared: Long, val differences: List<String>)

    /** Vergleicht zwei Bäume: Typ, Rechte, Größe, mtime (Sekunden; nicht bei Symlinks), Link-Ziel, SHA-256. */
    private fun compareTrees(a: Path, b: Path, ignored: Set<String>): Diff {
        val differences = ArrayList<String>()
        var compared = 0L
        fun mode(p: Path) = runCatching { Files.getAttribute(p, "unix:mode", LinkOption.NOFOLLOW_LINKS) as Int }.getOrDefault(0) and 0x1FF
        fun visit(rel: String) {
            val pa = if (rel.isEmpty()) a else a.resolve(rel)
            val pb = if (rel.isEmpty()) b else b.resolve(rel)
            val aa = FileTrees.attributesOrNull(pa) ?: return
            if (aa.isOther) return // Sockets/FIFOs werden bewusst nicht gesichert
            if (rel in ignored) return
            compared++
            val ab = FileTrees.attributesOrNull(pb)
            if (ab == null) {
                differences += "fehlt: /$rel"
                return
            }
            val type = { x: java.nio.file.attribute.BasicFileAttributes -> if (x.isSymbolicLink) 'l' else if (x.isDirectory) 'd' else 'f' }
            if (type(aa) != type(ab)) {
                differences += "Typ: /$rel"
                return
            }
            when {
                aa.isSymbolicLink -> if (Files.readSymbolicLink(pa) != Files.readSymbolicLink(pb)) differences += "Link-Ziel: /$rel"
                else -> {
                    if (mode(pa) != mode(pb)) differences += "Rechte: /$rel ${mode(pa).toString(8)} ≠ ${mode(pb).toString(8)}"
                    if (aa.lastModifiedTime().toInstant().epochSecond != ab.lastModifiedTime().toInstant().epochSecond) differences += "mtime: /$rel"
                    if (aa.isRegularFile && (aa.size() != ab.size() || !sha(pa).contentEquals(sha(pb)))) differences += "Inhalt: /$rel"
                }
            }
            if (aa.isDirectory) {
                FileTrees.listChildren(pa).forEach { child -> visit(if (rel.isEmpty()) child.fileName.toString() else "$rel/${child.fileName}") }
                val extra = FileTrees.listChildren(pb).map { it.fileName.toString() } - FileTrees.listChildren(pa).map { it.fileName.toString() }.toSet()
                extra.forEach { differences += "zusätzlich: /$rel/$it" }
            }
        }
        visit("")
        return Diff(compared, differences)
    }

    private fun sha(p: Path): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(p, LinkOption.NOFOLLOW_LINKS).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest()
    }

    private fun environment(base: File, rootfs: File): LinuxEnvironment {
        val prop = { k: String -> File(System.getProperty("aether.e2e.$k") ?: error("aether.e2e.$k fehlt")) }
        val config = ProotConfig(
            prootExecutable = prop("proot"),
            loaderExecutable = prop("loader"),
            tmpDirectory = File(base, "proot-tmp").apply { mkdirs() },
            qemuExecutable = System.getProperty("aether.e2e.qemu")?.let(::File),
        )
        val extraBindings = System.getProperty("aether.e2e.cabundle")?.let { listOf(Binding(it, "/etc/ssl/certs/ca-certificates.crt")) }.orEmpty()
        return LinuxEnvironment(
            rootfs = rootfs.absoluteFile,
            stateDirectory = File(rootfs.parentFile, "state"),
            runtime = ProotRuntime(config),
            runner = JvmProcessRunner(DefaultDispatcherProvider),
            host = object : HostEnvironment {
                override fun nameservers() = listOf("1.1.1.1")
                override fun facts() = GuestBindings.HostFacts(
                    Runtime.getRuntime().availableProcessors(),
                    File("/proc/uptime").readText().substringBefore('.').toLong(),
                    System.getProperty("os.version"),
                )
            },
            extraBindings = extraBindings,
            hostname = "e2e-host",
        )
    }

    private companion object {
        const val MIB = 1024L * 1024
    }
}
