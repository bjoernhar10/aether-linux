package org.aetherlinux.runtime.linux

import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.runBlocking
import org.aetherlinux.core.DefaultDispatcherProvider
import org.aetherlinux.rootfs.RootfsInstallState
import org.aetherlinux.rootfs.RootfsInstaller
import org.aetherlinux.rootfs.RootfsLayout
import org.aetherlinux.rootfs.RootfsSource
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.process.JvmProcessRunner
import org.aetherlinux.runtime.proot.Binding
import org.aetherlinux.runtime.proot.GuestBindings
import org.aetherlinux.runtime.proot.ProotConfig
import org.aetherlinux.runtime.proot.ProotRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * End-to-End-Test der gesamten Kette mit echtem Arch-Linux-ARM-RootFS:
 * HTTPS-Download → OpenPGP-Prüfung → Entpacken → Konfiguration →
 * PRoot → Ersteinrichtung → Selbsttest → „Neustart“ → Persistenz.
 *
 * Läuft auf einem x86_64-Linux-Host: PRoot wird für den Host gebaut und führt
 * die AArch64-Binaries über qemu-user aus (`--qemu`). Auf dem Tablet entfällt
 * qemu. Nur aktiv mit `-Paether.e2e.dir=...` (siehe tools/runtime-e2e).
 */
class ArchEndToEndTest {
    private val dir = System.getProperty("aether.e2e.dir")
    private val report = StringBuilder()

    private fun log(line: String) {
        println(line)
        report.append(line).append('\n')
        File(dir, "report.md").writeText(report.toString())
    }

    @Test
    fun fullChainOnRealRootfs() = runBlocking {
        assumeTrue("E2E nur mit -Paether.e2e.dir", dir != null)
        val base = File(dir!!).absoluteFile
        val layout = RootfsLayout(File(base, "instance/rootfs"))
        log("# Aether Linux – End-to-End-Test (Host + qemu-user)\n")
        log("- Start: ${java.time.Instant.now()}")

        // 1. Installation (echter HTTPS-Download, Signaturprüfung, Entpacken)
        if (!layout.isInstalled) {
            val installer = RootfsInstaller(File(base, "downloads"), deleteArchiveAfterInstall = false)
            var lastPhase = ""
            var final: RootfsInstallState? = null
            val t0 = System.currentTimeMillis()
            installer.install(RootfsSource.ARCH_LINUX_ARM_AARCH64, layout, hostNameservers()).collect { s ->
                val phase = s.javaClass.simpleName
                if (phase != lastPhase) {
                    log("- Installationsphase: $phase (${(System.currentTimeMillis() - t0) / 1000} s) – $s")
                    lastPhase = phase
                }
                final = s
            }
            log("- Installationsergebnis: $final")
            assertTrue(final is RootfsInstallState.Completed)
        } else {
            log("- RootFS bereits installiert (Wiederholungslauf)")
        }

        val env = environment(base, layout)
        // Wiederholungslauf mit älterem RootFS: aktuelle Host-Konfiguration anwenden.
        env.files.readText("etc/nsswitch.conf")?.let { env.files.writeText("etc/nsswitch.conf", org.aetherlinux.rootfs.ArchConfigurator.patchNsswitch(it)) }

        // 2. Grundbefehle vor der Einrichtung
        log("\n## Grundbefehle\n")
        for (cmd in listOf("uname -m", "cat /etc/os-release", "pacman --version", "echo \$BASH_VERSION", "id")) {
            val r = env.run(GuestCommand.script(cmd), 5.minutes)
            log("### `$cmd` (exit ${r.exitCode})\n```\n${(r.stdout + r.stderr).joinToString("\n")}\n```")
            assertTrue(cmd, r.succeeded)
        }

        // 3. Ersteinrichtung
        val bootstrap = ArchBootstrap(env)
        if (!bootstrap.isBootstrapped()) {
            log("\n## Ersteinrichtung\n")
            val options = ArchBootstrap.Options(
                fullUpgrade = System.getProperty("aether.e2e.fullUpgrade", "true").toBoolean(),
                userName = "aether",
            )
            var failed: ArchBootstrap.Event.Failed? = null
            val tail = ArrayDeque<String>()
            bootstrap.run(options).collect { e ->
                when (e) {
                    is ArchBootstrap.Event.StepStarted -> log("- Schritt ${e.index + 1}/${e.total}: ${e.step.title} …")
                    is ArchBootstrap.Event.Output -> { tail.addLast(e.line); if (tail.size > 15) tail.removeFirst() }
                    is ArchBootstrap.Event.StepFinished -> {
                        log("  - exit ${e.result.exitCode}, ${e.result.durationMillis / 1000} s; letzte Ausgabe:\n```\n${tail.joinToString("\n")}\n```")
                        tail.clear()
                    }
                    is ArchBootstrap.Event.Failed -> failed = e
                    ArchBootstrap.Event.Completed -> log("- Ersteinrichtung abgeschlossen")
                }
            }
            assertEquals(null, failed)
        }

        // 4. Selbsttest
        val user = GuestUsers.find(env.files, "aether")
        log("\n## Selbsttest (1. Lauf)\n")
        // DNS-Ziel: Der DNS-Server dieser Test-Sandbox löst nur freigegebene Namen auf.
        val dnsHost = System.getProperty("aether.e2e.dnsHost", "archlinuxarm.org")
        val results = RuntimeSelfTest(env).run(RuntimeSelfTest(env).checks(user = user, dnsHost = dnsHost)) { r ->
            log("- **${r.outcome}** ${r.check.title}\n```\n${r.output.lines().take(12).joinToString("\n")}\n```")
        }

        // 5. „Neustart“: neue Umgebung, neuer PRoot-Prozess; Marke und Paket müssen bleiben.
        log("\n## Persistenz nach Neustart (neuer PRoot-Prozess)\n")
        val env2 = environment(base, layout)
        val again = env2.run(GuestCommand.script(RuntimeSelfTest.PERSISTENCE_SCRIPT + "\npacman -Q tree"), 2.minutes)
        log("```\n${(again.stdout + again.stderr).joinToString("\n")}\n```")
        assertTrue(again.succeeded && again.stdout.first().startsWith("vorher: 20"))

        // 6. Entwicklungswerkzeuge (optional, groß)
        if (System.getProperty("aether.e2e.devtools", "false").toBoolean()) {
            log("\n## Entwicklungswerkzeuge\n")
            val pkgs = listOf("base-devel", "git", "python", "nodejs", "gcc", "rust", "openssh", "make")
            val install = env2.run(GuestCommand.script(PackageProfiles.installScript(pkgs)), 3.hours)
            log("- Installation ${pkgs.joinToString()}: exit ${install.exitCode}, ${install.durationMillis / 1000} s\n```\n${(install.stdout + install.stderr).takeLast(10).joinToString("\n")}\n```")
            assertTrue("Installation der Entwicklungswerkzeuge", install.succeeded)
            val smoke = """set -e
git --version
python -c 'import sys, ssl; print("python", sys.version.split()[0], ssl.OPENSSL_VERSION)'
node -e 'console.log("node", process.version, process.arch)'
printf '#include <stdio.h>\nint main(void){puts("gcc ok");return 0;}\n' > /tmp/t.c && gcc /tmp/t.c -o /tmp/t && /tmp/t
rustc --version
printf 'fn main(){println!("rust ok");}\n' > /tmp/t.rs && rustc -o /tmp/tr /tmp/t.rs && /tmp/tr
ssh -V"""
            val r = env2.run(GuestCommand.script(smoke, user ?: GuestUser.ROOT), 1.hours)
            log("- Werkzeug-Test (als ${user?.name ?: "root"}): exit ${r.exitCode}\n```\n${(r.stdout + r.stderr).joinToString("\n")}\n```")
            assertTrue("Werkzeug-Test", r.succeeded)

            // AUR: vollständiger Ablauf über AurSupport (Benutzer ↔ root, ohne sudo)
            val aurUser = requireNotNull(user) { "AUR-Test braucht den Benutzer aether" }
            log("\n## AUR-Build (pfetch-git, über aether-aur-build)\n")
            for (step in org.aetherlinux.rootfs.AurSupport.buildPlan("pfetch-git", aurUser.name)) {
                val asUser = if (step.runAs == org.aetherlinux.rootfs.AurSupport.RunAs.USER) aurUser else GuestUser.ROOT
                val res = env2.run(GuestCommand(step.argv, asUser), 1.hours)
                log("- ${step.description} (als ${asUser.name}): exit ${res.exitCode}, ${res.durationMillis / 1000} s\n```\n${(res.stdout + res.stderr).takeLast(8).joinToString("\n")}\n```")
                assertTrue(step.description, res.succeeded)
            }
            val check = env2.run(GuestCommand.script("pacman -Qi pfetch-git | head -3 && command -v pfetch", aurUser), 5.minutes)
            log("```\n${(check.stdout + check.stderr).joinToString("\n")}\n```")
            assertTrue("pfetch installiert", check.succeeded)
        }

        log("\n- Ende: ${java.time.Instant.now()}")
        val failedChecks = results.filter { it.outcome != RuntimeSelfTest.Outcome.PASS }
        assertTrue("Fehlgeschlagen: ${failedChecks.map { it.check.id }}", failedChecks.isEmpty())
    }

    private fun environment(base: File, layout: RootfsLayout): LinuxEnvironment {
        val prop = { k: String -> File(System.getProperty("aether.e2e.$k") ?: error("aether.e2e.$k fehlt")) }
        val config = ProotConfig(
            prootExecutable = prop("proot"),
            loaderExecutable = prop("loader"),
            tmpDirectory = File(base, "proot-tmp").apply { mkdirs() },
            qemuExecutable = System.getProperty("aether.e2e.qemu")?.let(::File),
        )
        // Nur im Test: Die Sandbox dieses Hosts erlaubt HTTPS nur über einen
        // TLS-prüfenden Proxy. Dessen CA und Proxy-Variablen werden in den Gast
        // gereicht; auf dem Gerät entfällt das.
        val proxy = System.getenv("https_proxy") ?: System.getenv("HTTPS_PROXY")
        val extraEnv = proxy?.let { mapOf("https_proxy" to it, "HTTPS_PROXY" to it) }.orEmpty()
        val extraBindings = System.getProperty("aether.e2e.cabundle")?.let {
            listOf(Binding(it, "/etc/ssl/certs/ca-certificates.crt"))
        }.orEmpty()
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
