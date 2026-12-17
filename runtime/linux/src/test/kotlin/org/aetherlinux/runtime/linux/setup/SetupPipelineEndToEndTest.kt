package org.aetherlinux.runtime.linux.setup

import java.io.File
import kotlinx.coroutines.runBlocking
import org.aetherlinux.core.DefaultDispatcherProvider
import org.aetherlinux.rootfs.RootfsInstaller
import org.aetherlinux.rootfs.RootfsLayout
import org.aetherlinux.rootfs.RootfsSource
import org.aetherlinux.runtime.linux.HostEnvironment
import org.aetherlinux.runtime.linux.LinuxEnvironment
import org.aetherlinux.runtime.process.JvmProcessRunner
import org.aetherlinux.runtime.proot.Binding
import org.aetherlinux.runtime.proot.GuestBindings
import org.aetherlinux.runtime.proot.ProotConfig
import org.aetherlinux.runtime.proot.ProotRuntime
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Einrichtungs-Pipeline des Assistenten gegen ein echtes Arch-Linux-ARM-RootFS
 * (Host + qemu-user, wie [org.aetherlinux.runtime.linux.ArchEndToEndTest]).
 * Nutzt eine vorhandene Instanz unter `<e2e.dir>/instance/rootfs` oder lädt
 * sie herunter. Führt alle Stufen echt aus: pacman-Initialisierung,
 * Größenmessung im Gast, Paketinstallation, Benutzer, Überprüfung, Marker.
 *
 *   ./gradlew :runtime:linux:test --tests '*SetupPipelineEndToEnd*' -Paether.e2e.dir=... \
 *       -Paether.e2e.proot=... -Paether.e2e.loader=... -Paether.e2e.qemu=... [-Paether.e2e.profile=developer]
 */
class SetupPipelineEndToEndTest {
    private val dir = System.getProperty("aether.e2e.dir")

    @Test
    fun setupPipelineOnRealRootfs() = runBlocking {
        assumeTrue("E2E nur mit -Paether.e2e.dir", dir != null)
        val base = File(dir!!).absoluteFile
        val profile = InstallProfile.of(System.getProperty("aether.e2e.profile", "developer")) ?: InstallProfile.DEVELOPER
        val layout = RootfsLayout(File(base, "instance/rootfs"))
        val stateDir = File(base, "setup-e2e").apply { deleteRecursively(); mkdirs() }
        val store = SetupStore(stateDir)
        store.save(SetupRecord(instanceId = "e2e", profile = profile, userName = "aether"))
        val report = StringBuilder("# Einrichtungs-Pipeline (Host + qemu-user)\n\n- Profil: ${profile.title}\n- Start: ${java.time.Instant.now()}\n")
        val reportFile = File(base, "setup-report.md")

        val environment = environment(base, layout)
        val pipeline = SetupPipeline(
            store = store,
            source = RootfsSource.ARCH_LINUX_ARM_AARCH64,
            layout = layout,
            rootfs = RootfsInstaller(File(base, "downloads"), deleteArchiveAfterInstall = false),
            nameservers = ::hostNameservers,
            shell = { GuestShell.of(environment) },
            freeBytes = { layout.root.absoluteFile.parentFile.usableSpace },
        )
        val t0 = System.currentTimeMillis()
        var lastStage: SetupStage? = null
        var progressEvents = 0
        pipeline.run().collect { event ->
            when (event) {
                is SetupEvent.Progress -> {
                    progressEvents++
                    if (event.stage != lastStage) {
                        lastStage = event.stage
                        report.append("- ${(System.currentTimeMillis() - t0) / 1000} s: ${event.stage.title}\n")
                    }
                }
                is SetupEvent.Verified -> report.append("  - ${if (event.outcome.passed) "OK" else "FEHLER"} ${event.outcome.title}: `${event.outcome.output.lines().joinToString(" | ").take(300)}`\n")
                is SetupEvent.RecordChanged, is SetupEvent.Log -> Unit
            }
            reportFile.writeText(report.toString())
        }
        val record = checkNotNull(store.load())
        report.append("\n- Ende nach ${(System.currentTimeMillis() - t0) / 1000} s, Fortschrittsereignisse: $progressEvents\n")
        report.append("- Status: ${record.status}, Stufen: ${record.completedStages}, Fehler: ${record.error}\n")
        report.append("- Gemessen (noch fehlende Pakete): Download ${record.measuredDownloadBytes} B, installiert ${record.measuredInstalledBytes} B\n")

        // Messskript ohne --needed: Bedarf aller Profilpakete samt Abhängigkeiten, die nicht installiert sind.
        val full = environment.run(org.aetherlinux.runtime.api.GuestCommand.script(SetupPipeline.measureScript(profile.packages).replace("--needed ", "")))
        report.append("- Messung ohne --needed: `${(full.stdout + full.stderr).lastOrNull()}`\n")
        report.append("\n## Protokoll (Ende)\n```\n${store.tail(25).joinToString("\n")}\n```\n")
        reportFile.writeText(report.toString())
        println(report)
        assertTrue("Einrichtung nicht abgeschlossen: ${record.error}", record.isComplete)
        assertTrue(record.verification.all { it.passed })
    }

    private fun environment(base: File, layout: RootfsLayout): LinuxEnvironment {
        val prop = { k: String -> File(System.getProperty("aether.e2e.$k") ?: error("aether.e2e.$k fehlt")) }
        val config = ProotConfig(
            prootExecutable = prop("proot"),
            loaderExecutable = prop("loader"),
            tmpDirectory = File(base, "proot-tmp").apply { mkdirs() },
            qemuExecutable = System.getProperty("aether.e2e.qemu")?.let(::File),
        )
        // Nur im Test: HTTPS dieser Sandbox läuft über einen TLS-prüfenden Proxy.
        val proxy = System.getenv("https_proxy") ?: System.getenv("HTTPS_PROXY")
        val extraEnv = proxy?.let { mapOf("https_proxy" to it, "HTTPS_PROXY" to it) }.orEmpty()
        val extraBindings = System.getProperty("aether.e2e.cabundle")?.let { listOf(Binding(it, "/etc/ssl/certs/ca-certificates.crt")) }.orEmpty()
        return LinuxEnvironment(
            rootfs = layout.root.absoluteFile,
            stateDirectory = File(base, "instance/state"),
            runtime = ProotRuntime(config),
            runner = JvmProcessRunner(DefaultDispatcherProvider),
            host = object : HostEnvironment {
                override fun nameservers() = hostNameservers()
                override fun facts() = GuestBindings.HostFacts(
                    Runtime.getRuntime().availableProcessors(),
                    File("/proc/uptime").readText().substringBefore('.').toLong(),
                    System.getProperty("os.version"),
                )
            },
            extraBindings = extraBindings,
            extraEnvironment = extraEnv,
        )
    }

    private fun hostNameservers(): List<String> =
        File("/etc/resolv.conf").readLines().filter { it.startsWith("nameserver") }.map { it.substringAfter("nameserver").trim() }
}
