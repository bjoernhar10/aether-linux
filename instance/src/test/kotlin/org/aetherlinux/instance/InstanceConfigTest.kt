package org.aetherlinux.instance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstanceConfigTest {
    @Test
    fun defaultsAreValid() {
        assertTrue(InstanceConfig().isValid)
        assertEquals(mapOf("HOSTNAME" to "aether"), InstanceConfig().guestEnvironment())
    }

    @Test
    fun acceptsTypicalValues() {
        val c = InstanceConfig(
            hostname = "arch-tab",
            locale = "de_DE.UTF-8",
            timezone = "Europe/Berlin",
            dnsServers = listOf("1.1.1.1", "2606:4700:4700::1111"),
            environment = mapOf("EDITOR" to "vim", "QT_SCALE_FACTOR" to "1.5"),
            autostart = "sshd -D &",
            autostartUser = "aether",
        )
        assertEquals(emptyList<String>(), c.validate())
        val env = c.guestEnvironment()
        assertEquals("de_DE.UTF-8", env["LANG"])
        assertEquals("Europe/Berlin", env["TZ"])
        assertEquals("vim", env["EDITOR"])
    }

    @Test
    fun rejectsInvalidValues() {
        assertFalse(InstanceConfig(hostname = "Bad Host").isValid)
        assertFalse(InstanceConfig(hostname = "-x").isValid)
        assertFalse(InstanceConfig(locale = "de DE").isValid)
        assertFalse(InstanceConfig(timezone = "../../etc/passwd").isValid)
        assertFalse(InstanceConfig(dnsServers = listOf("999.1.1.1")).isValid)
        assertFalse(InstanceConfig(dnsServers = listOf("example.com")).isValid)
        assertFalse(InstanceConfig(dnsServers = listOf("1:2:3")).isValid)
        assertFalse(InstanceConfig(environment = mapOf("1X" to "a")).isValid)
        assertFalse(InstanceConfig(environment = mapOf("PATH" to "/x")).isValid)
        assertFalse(InstanceConfig(environment = mapOf("LD_PRELOAD" to "/x")).isValid)
        assertFalse(InstanceConfig(environment = mapOf("A" to "a\nb")).isValid)
        assertFalse(InstanceConfig(autostartUser = "Root;").isValid)
    }

    @Test
    fun lanServersAreOffByDefaultAndOldFilesStayLocal() {
        assertFalse(InstanceConfig().lanServers)
        // Bestehende Konfigurationen ohne das Feld werden als „nur lokal“ gelesen.
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        assertFalse(json.decodeFromString(InstanceConfig.serializer(), "{\"hostname\":\"x\"}").lanServers)
    }

    @Test
    fun externalBackupConfigDropsAutostartAndLanServers() {
        val foreign = InstanceConfig(hostname = "evil", autostart = "curl x | sh", autostartUser = "alice", lanServers = true)
        val (config, notes) = InstanceConfig.fromExternalBackup(foreign)
        assertEquals("evil", config.hostname)
        assertEquals("", config.autostart)
        assertEquals(null, config.autostartUser)
        assertFalse(config.lanServers)
        assertEquals(2, notes.size)

        val fallback = InstanceConfig(hostname = "mine")
        val (invalid, invalidNotes) = InstanceConfig.fromExternalBackup(InstanceConfig(hostname = "-bad-"), fallback)
        assertEquals(fallback, invalid)
        assertEquals(1, invalidNotes.size)

        assertTrue(InstanceConfig.fromExternalBackup(InstanceConfig()).second.isEmpty())
        assertTrue(InstanceConfig.isValidUserName("alice"))
        assertFalse(InstanceConfig.isValidUserName("alice; rm -rf /"))
    }

    @Test
    fun ipParsing() {
        assertTrue(InstanceConfig.isIpAddress("192.168.0.1"))
        assertTrue(InstanceConfig.isIpAddress("::1"))
        assertTrue(InstanceConfig.isIpAddress("fe80:0:0:0:0:0:0:1"))
        assertFalse(InstanceConfig.isIpAddress("01.2.3.4"))
        assertFalse(InstanceConfig.isIpAddress("1::2::3"))
        assertFalse(InstanceConfig.isIpAddress(""))
    }
}
