package org.aetherlinux.rootfs

import java.nio.file.Files
import java.nio.file.Paths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DistributionTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun onlyArchIsInstallableOthersArePlanned() {
        assertTrue(Distributions.ARCH_LINUX_ARM.installable)
        listOf(Distributions.DEBIAN, Distributions.UBUNTU, Distributions.FEDORA, Distributions.ALPINE).forEach {
            assertEquals(SupportLevel.PLANNED, it.support)
            assertFalse(it.installable)
        }
        assertEquals(Distributions.ARCH_LINUX_ARM, Distributions.bySourceId(RootfsSource.ARCH_LINUX_ARM_AARCH64.id))
    }

    @Test
    fun packageManagersBuildNonInteractiveCommands() {
        assertEquals("pacman -Syu --needed --noconfirm git vim", PackageManagerKind.PACMAN.installCommand(listOf("git", "vim")))
        assertTrue(PackageManagerKind.APT.installCommand(listOf("git")).contains("apt-get install -y git"))
        assertEquals("dnf install -y git", PackageManagerKind.DNF.installCommand(listOf("git")))
        assertEquals("apk update && apk add git", PackageManagerKind.APK.installCommand(listOf("git")))
    }

    @Test(expected = IllegalArgumentException::class)
    fun packageNamesAreValidated() {
        PackageManagerKind.APT.installCommand(listOf("git; rm -rf /"))
    }

    @Test
    fun parsesOsReleaseAndDetectsDistributions() {
        val arch = OsRelease.parse(
            """
            NAME="Arch Linux ARM"
            PRETTY_NAME="Arch Linux ARM"
            ID=archarm
            ID_LIKE=arch
            # Kommentar
            HOME_URL="https://archlinuxarm.org/"
            """.trimIndent(),
        )
        assertEquals("Arch Linux ARM", arch.prettyName)
        assertEquals(Distributions.ARCH_LINUX_ARM, Distributions.detect(arch))

        val ubuntu = OsRelease.parse("ID=ubuntu\nID_LIKE=debian\nVERSION_ID=\"24.04\"\nPRETTY_NAME='Ubuntu 24.04 LTS'\n")
        assertEquals(Distributions.UBUNTU, Distributions.detect(ubuntu))
        assertEquals("24.04", ubuntu.versionId)
        assertEquals("Ubuntu 24.04 LTS", ubuntu.prettyName)

        val mint = OsRelease.parse("ID=linuxmint\nID_LIKE=\"ubuntu debian\"\n")
        assertEquals(Distributions.UBUNTU, Distributions.detect(mint))
        assertEquals(Distributions.ALPINE, Distributions.detect(OsRelease.parse("ID=alpine")))
        assertEquals(Distributions.FEDORA, Distributions.detect(OsRelease.parse("ID=fedora")))
        assertNull(Distributions.detect(OsRelease.parse("ID=gentoo")))
        assertEquals("a\"b", OsRelease.parse("PRETTY_NAME=\"a\\\"b\"").prettyName)
    }

    @Test
    fun inspectsRootfsFollowingGuestSymlinks() {
        val root = tmp.newFolder("rootfs").toPath()
        Files.createDirectories(root.resolve("usr/lib"))
        Files.createDirectories(root.resolve("usr/bin"))
        Files.createDirectories(root.resolve("etc"))
        Files.writeString(root.resolve("usr/lib/os-release"), "ID=archarm\nPRETTY_NAME=\"Arch Linux ARM\"\n")
        Files.createSymbolicLink(root.resolve("etc/os-release"), Paths.get("../usr/lib/os-release"))
        Files.createSymbolicLink(root.resolve("bin"), Paths.get("usr/bin"))
        // absolutes Ziel: muss im RootFS aufgelöst werden, nicht auf dem Host
        Files.createSymbolicLink(root.resolve("usr/bin/sh"), Paths.get("/usr/bin/bash"))
        val elf = ByteArray(64)
        byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1).copyInto(elf)
        elf[18] = 0xB7.toByte()
        Files.write(root.resolve("usr/bin/bash"), elf)

        val system = InstalledSystem.inspect(GuestFiles(root.toFile()))
        assertEquals("Arch Linux ARM", system.title)
        assertEquals(Distributions.ARCH_LINUX_ARM, system.distribution)
        assertEquals("aarch64", system.architecture)
    }

    @Test
    fun guestLinkResolutionStaysInsideRootfs() {
        val root = tmp.newFolder("r2").toPath()
        Files.createSymbolicLink(root.resolve("up"), Paths.get("../../../../etc"))
        Files.createSymbolicLink(root.resolve("loop"), Paths.get("loop"))
        val files = GuestFiles(root.toFile())
        val resolved = files.resolveFollowingLinks("/up/passwd")!!
        assertEquals(root.toAbsolutePath().normalize().resolve("etc/passwd"), resolved)
        assertNull(files.resolveFollowingLinks("/loop/x"))
        assertNull(ElfArchitecture.of(root.resolve("missing")))
    }
}
