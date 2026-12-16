package org.aetherlinux.runtime.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestUsersAndPackagesTest {

    private val passwd = """
        root:x:0:0::/root:/usr/bin/bash
        bin:x:1:1::/:/usr/bin/nologin
        # Kommentar
        alpm:x:946:946:Arch Linux Package Management:/:/usr/bin/nologin
        aether:x:1001:1001::/home/aether:/bin/bash
        kaputt:x:abc:1::/:/bin/sh
        kurz:x:1002
        nobody:x:65534:65534:Kernel Overflow User:/:/usr/bin/nologin
    """.trimIndent()

    @Test
    fun `parsePasswd liest gültige Zeilen und überspringt fehlerhafte`() {
        val users = GuestUsers.parsePasswd(passwd)
        assertEquals(listOf("root", "bin", "alpm", "aether", "nobody"), users.map { it.name })
        val aether = users.single { it.name == "aether" }
        assertEquals(1001, aether.uid)
        assertEquals("/home/aether", aether.home)
        assertEquals("/bin/bash", aether.shell)
    }

    @Test
    fun `Benutzernamen werden streng geprüft`() {
        assertTrue(GuestUsers.isValidName("aether"))
        assertTrue(GuestUsers.isValidName("dev_user-2"))
        for (bad in listOf("root", "nobody", "Aether", "1abc", "a b", "a;rm -rf /", "", "x".repeat(40))) {
            assertFalse(bad, GuestUsers.isValidName(bad))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `useradd-Skript lehnt Shell-Sonderzeichen ab`() {
        GuestUsers.createUserScript("a\$(id)")
    }

    @Test
    fun `useradd-Skript ist idempotent und legt wheel-Mitglied an`() {
        val script = GuestUsers.createUserScript("aether")
        assertTrue(script.startsWith("id -u aether >/dev/null 2>&1 ||"))
        assertTrue("--groups wheel" in script)
    }

    @Test
    fun `Paketinstallation nutzt immer -Syu und prüft Namen`() {
        assertEquals("pacman -Syu --needed --noconfirm git python", PackageProfiles.installScript(listOf("git", "python")))
        assertTrue(PackageProfiles.DEVELOPMENT.installScript().startsWith("pacman -Syu --needed --noconfirm base-devel git"))
        for (bad in listOf(listOf<String>(), listOf("git; reboot"), listOf("-Rns"), listOf("Git"))) {
            assertTrue(runCatching { PackageProfiles.installScript(bad) }.isFailure)
        }
    }

    @Test
    fun `Kompatibilitätshinweise täuschen keine Unterstützung vor`() {
        for (pkg in listOf("systemd", "docker", "podman", "flatpak", "linux-aarch64", "dkms", "strace", "sudo")) {
            assertEquals(pkg, PackageCompatibility.Level.UNSUPPORTED, PackageCompatibility.noteFor(pkg)?.level)
        }
        assertEquals(PackageCompatibility.Level.LIMITED, PackageCompatibility.noteFor("openssh")?.level)
    }

    @Test
    fun `Standard-Shell wird installiert und per usermod gesetzt`() {
        val script = GuestUsers.changeShellScript("aether", GuestUsers.LoginShell.ZSH)
        assertTrue(script.startsWith("pacman -Syu --needed --noconfirm zsh && "))
        assertTrue(script.contains("usermod --shell /usr/bin/zsh aether"))
        assertTrue(GuestUsers.changeShellScript("root", GuestUsers.LoginShell.FISH).contains("usermod --shell /usr/bin/fish root"))
        assertEquals(GuestUsers.LoginShell.BASH, GuestUsers.LoginShell.of("/usr/bin/bash"))
        assertEquals(GuestUsers.LoginShell.FISH, GuestUsers.LoginShell.of("/usr/bin/fish"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `Standard-Shell lehnt ungültige Namen ab`() {
        GuestUsers.changeShellScript("a;rm -rf /", GuestUsers.LoginShell.BASH)
    }

    @Test
    fun `Terminal-Profil enthält die getesteten Programme`() {
        assertEquals(listOf("tmux", "neovim", "htop", "zsh", "fish"), PackageProfiles.TERMINAL.packages)
        assertTrue(PackageProfiles.TERMINAL in PackageProfiles.ALL)
    }
}
