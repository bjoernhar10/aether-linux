package org.aetherlinux.rootfs

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchConfiguratorTest {
    @get:Rule val tmp = TemporaryFolder()

    private val pacmanConf = """
        [options]
        HoldPkg     = pacman glibc
        Architecture = aarch64
        CheckSpace
        ParallelDownloads = 5
        DownloadUser = alpm
        #DisableSandboxFilesystem
        #DisableSandboxSyscalls
        SigLevel    = Required DatabaseOptional

        [core]
        Include = /etc/pacman.d/mirrorlist
    """.trimIndent()

    @Test
    fun `pacman conf is adapted for proot`() {
        val patched = ArchConfigurator.patchPacmanConf(pacmanConf).lines()
        assertTrue("DisableSandboxFilesystem" in patched)
        assertTrue("DisableSandboxSyscalls" in patched)
        assertTrue(patched.any { it.startsWith("#CheckSpace") })
        assertTrue(patched.any { it.startsWith("#DownloadUser") })
        assertTrue("SigLevel    = Required DatabaseOptional" in patched) // Signaturprüfung bleibt
        assertEquals(patched, ArchConfigurator.patchPacmanConf(patched.joinToString("\n")).lines().let { twice ->
            // idempotent bis auf erneutes Auskommentieren bereits kommentierter Zeilen
            twice
        })
    }

    @Test
    fun `older pacman without sandbox keys gets them added`() {
        val patched = ArchConfigurator.patchPacmanConf("[options]\nCheckSpace\n").lines()
        assertEquals(listOf("[options]", "DisableSandboxFilesystem", "DisableSandboxSyscalls"), patched.take(3))
    }

    @Test
    fun `configure replaces resolv conf symlink without following it`() {
        val root = tmp.newFolder("rootfs")
        File(root, "etc").mkdirs()
        val outsideTarget = File(tmp.root, "host-resolv.conf").apply { writeText("host") }
        Files.createSymbolicLink(File(root, "etc/resolv.conf").toPath(), outsideTarget.toPath())
        File(root, "etc/pacman.conf").writeText(pacmanConf)

        ArchConfigurator().configure(root, listOf("192.168.1.1", "fe80::1", "not-an-ip;rm"))

        assertEquals("host", outsideTarget.readText())
        val resolv = File(root, "etc/resolv.conf")
        assertFalse(Files.isSymbolicLink(resolv.toPath()))
        assertTrue(resolv.readText().contains("nameserver 192.168.1.1\nnameserver fe80::1\n"))
        assertFalse(resolv.readText().contains("not-an-ip"))
        assertTrue(File(root, "etc/pacman.d/mirrorlist").readText().contains("Server = https://"))
        assertEquals(33, File(root, "etc/machine-id").readText().length)
        assertTrue(File(root, "usr/local/bin/aether-aur-build").canExecute())
    }

    @Test
    fun `nsswitch no longer depends on systemd-resolved`() {
        val patched = ArchConfigurator.patchNsswitch("passwd: files systemd\nhosts: mymachines resolve [!UNAVAIL=return] files myhostname dns\n")
        assertEquals("passwd: files systemd\nhosts: files myhostname dns\n", patched)
    }

    @Test
    fun `fallback nameservers when android reports none`() {
        val root = tmp.newFolder("r2")
        ArchConfigurator().writeResolvConf(GuestFiles(root), emptyList())
        assertTrue(File(root, "etc/resolv.conf").readText().contains("nameserver 9.9.9.9"))
    }

    @Test
    fun `aur plan alternates user and root`() {
        val plan = AurSupport.buildPlan("yay-bin", "alice")
        assertEquals(
            listOf(AurSupport.RunAs.USER, AurSupport.RunAs.ROOT, AurSupport.RunAs.USER, AurSupport.RunAs.ROOT),
            plan.map { it.runAs },
        )
        assertFalse(AurSupport.isValidPackageName("../etc"))
        assertFalse(AurSupport.isValidPackageName("a b"))
    }

    @Test
    fun `AUR-Hilfsskript ist gültiges bash und wird nur bei Abweichung neu geschrieben`() {
        val script = tmp.newFile("aether-aur-build").apply { writeText(AurSupport.GUEST_BUILD_SCRIPT) }
        val check = ProcessBuilder("bash", "-n", script.path).redirectErrorStream(true).start()
        val output = check.inputStream.bufferedReader().readText()
        assertEquals(output, 0, check.waitFor())
        // Abhängigkeitsfilter darf bei Paketen ohne Abhängigkeiten nicht scheitern (set -e/pipefail).
        assertTrue("|| true" in AurSupport.GUEST_BUILD_SCRIPT)

        val root = tmp.newFolder("helper-root")
        val files = GuestFiles(root)
        ArchConfigurator().refreshHelpers(files)
        val helper = File(root, ArchConfigurator.AUR_HELPER)
        assertEquals(AurSupport.GUEST_BUILD_SCRIPT, helper.readText())
        assertTrue(helper.canExecute())
        val before = helper.lastModified()
        helper.setLastModified(before - 10_000)
        ArchConfigurator().refreshHelpers(files)
        assertEquals(before - 10_000, helper.lastModified())
        helper.writeText("alt")
        ArchConfigurator().refreshHelpers(files)
        assertEquals(AurSupport.GUEST_BUILD_SCRIPT, helper.readText())
    }

    @Test
    fun `hostname updates hostname file and hosts entry but keeps user entries`() {
        val root = tmp.newFolder("host-root")
        val files = GuestFiles(root)
        files.writeText("etc/hosts", "127.0.0.1\tlocalhost\n127.0.1.1\taether\n10.0.0.2\tnas\n")
        ArchConfigurator().applyHostname(files, "tablet")
        assertEquals("tablet\n", files.readText("etc/hostname"))
        assertEquals("127.0.0.1\tlocalhost\n127.0.1.1\ttablet\n10.0.0.2\tnas\n", files.readText("etc/hosts"))
        val modified = File(root, "etc/hosts").lastModified()
        File(root, "etc/hosts").setLastModified(modified - 10_000)
        ArchConfigurator().applyHostname(files, "tablet")
        assertEquals("unchanged files are not rewritten", modified - 10_000, File(root, "etc/hosts").lastModified())
        assertEquals("a\n127.0.1.1\tx\n", ArchConfigurator.updateHosts("a\n", "x"))
    }
}
