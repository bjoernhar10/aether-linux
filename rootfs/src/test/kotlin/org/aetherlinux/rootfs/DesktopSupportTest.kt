package org.aetherlinux.rootfs

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Prüft das Gast-Skript `aether-desktop` mit der bash des Hosts. */
class DesktopSupportTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun bash(vararg args: String, env: Map<String, String> = emptyMap()): Pair<Int, String> {
        val script = tmp.newFile("aether-desktop").apply { writeText(DesktopSupport.GUEST_SCRIPT) }
        val pb = ProcessBuilder(listOf("bash", script.path) + args).redirectErrorStream(true)
        pb.environment().putAll(env)
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(30, TimeUnit.SECONDS))
        return p.exitValue() to out
    }

    private fun hasBash() = File("/bin/bash").canExecute() || File("/usr/bin/bash").canExecute()

    @Test
    fun `Skript ist syntaktisch gültiges bash`() {
        assumeTrue(hasBash())
        val script = tmp.newFile("syntax.sh").apply { writeText(DesktopSupport.GUEST_SCRIPT) }
        val p = ProcessBuilder("bash", "-n", script.path).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(out, 0, p.waitFor())
    }

    @Test
    fun `Sicherheitsrelevante Xvnc-Optionen sind gesetzt`() {
        val s = DesktopSupport.GUEST_SCRIPT
        listOf(
            "-rfbport -1", "-rfbunixmode 0600", "-SecurityTypes VncAuth", "-nolisten tcp", "-nolisten local",
            "-PasswordFile", "-auth \"\$XAUTHORITY\"", "umask 077", "-FrameRate=\"\$FPS\"",
        ).forEach { assertTrue("fehlt: $it", it in s) }
        assertFalse("keine Konfiguration per source", Regex("(^|\\s)(source|\\.)\\s+\"?\\\$D/session.conf").containsMatchIn(s))
    }

    @Test
    fun `check meldet fehlende Programme`() {
        assumeTrue(hasBash())
        val (code, out) = bash("check", env = mapOf("PATH" to "/usr/bin:/bin"))
        assertEquals(0, code)
        assertTrue(out, out.lines().any { it.startsWith("MISSING=") && "Xvnc" in it })
        assertTrue(out, out.lines().any { it.startsWith("PLASMA_MISSING=") && "kwin_wayland_wrapper" in it })
        assertTrue(out.lines().any { it.startsWith("RENDER_NODE=") })
    }

    @Test
    fun `manipulierte session_conf wird nicht ausgeführt`() {
        assumeTrue(hasBash())
        val dir = tmp.newFolder("display")
        val marker = File(tmp.root, "pwned")
        File(dir, "session.conf").writeText(
            "WIDTH=\$(touch ${marker.path})\nKEYMAP=de;touch ${marker.path}\nDPI=`touch ${marker.path}`\n" +
                "FPS=\$(touch ${marker.path})\nANIMATIONS=1;touch ${marker.path}\n",
        )
        File(dir, "vnc.passwd").writeBytes(ByteArray(8))
        // Ohne Xvnc endet „session“ nach dem Einlesen der Konfiguration mit Code 3.
        val (code, out) = bash("session", env = mapOf("AETHER_DISPLAY_DIR" to dir.path, "PATH" to "/usr/bin:/bin", "HOME" to tmp.root.path))
        assertEquals(out, 3, code)
        assertFalse("Befehl aus session.conf ausgeführt", marker.exists())
    }

    @Test
    fun `unbekannter Befehl liefert Nutzungshinweis`() {
        assumeTrue(hasBash())
        assertEquals(64, bash("bogus").first)
    }

    @Test
    fun `refreshHelpers installiert das Skript ausführbar`() {
        val root = tmp.newFolder("rootfs")
        ArchConfigurator().refreshHelpers(GuestFiles(root))
        val helper = File(root, DesktopSupport.GUEST_PATH)
        assertEquals(DesktopSupport.GUEST_SCRIPT, helper.readText())
        assertTrue(helper.canExecute())
        assertEquals(DesktopSupport.PROFILE_SCRIPT, File(root, DesktopSupport.PROFILE_PATH).readText())
        for ((path, text) in DesktopSupport.PLASMA_SOURCES) assertEquals(text, File(root, path).readText())
        assertTrue(DesktopSupport.PLASMA_SOURCES.values.all { "GPL-" in it })
    }

    /** Login-Shell eines Terminal-Tabs: übernimmt die veröffentlichte Sitzungsumgebung, überschreibt aber kein DISPLAY. */
    private fun loginDisplay(home: File, display: String?): String {
        val profile = tmp.newFile().apply { writeText(DesktopSupport.PROFILE_SCRIPT) }
        val pb = ProcessBuilder("bash", "-c", ". '${profile.path}'; echo \"${'$'}DISPLAY|${'$'}DBUS_SESSION_BUS_ADDRESS\"")
        pb.environment().apply { clear(); put("HOME", home.path); display?.let { put("DISPLAY", it) } }
        val p = pb.start()
        assertTrue(p.waitFor(30, TimeUnit.SECONDS))
        return p.inputStream.bufferedReader().readText().trim()
    }

    @Test
    fun `Profil übernimmt die Sitzungsumgebung nur ohne eigenes DISPLAY`() {
        assumeTrue(hasBash())
        val home = tmp.newFolder("home")
        assertEquals("|", loginDisplay(home, null))
        File(home, ".local/state/aether-desktop").apply { mkdirs() }.resolve("env")
            .writeText("export DISPLAY=:1\nexport DBUS_SESSION_BUS_ADDRESS=unix:path=/tmp/dbus-x\\,guid=1\n")
        assertEquals(":1|unix:path=/tmp/dbus-x,guid=1", loginDisplay(home, null))
        assertEquals(":7|", loginDisplay(home, ":7"))
    }
}
