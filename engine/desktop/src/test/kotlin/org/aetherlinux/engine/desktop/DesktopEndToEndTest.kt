package org.aetherlinux.engine.desktop

import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.aetherlinux.core.DefaultDispatcherProvider
import org.aetherlinux.engine.desktop.vnc.Keysyms
import org.aetherlinux.engine.desktop.vnc.RfbClient
import org.aetherlinux.rootfs.DesktopSupport
import org.aetherlinux.rootfs.RootfsLayout
import org.aetherlinux.runtime.api.GuestCommand
import org.aetherlinux.runtime.api.GuestUser
import org.aetherlinux.runtime.linux.GuestUsers
import org.aetherlinux.runtime.linux.HostEnvironment
import org.aetherlinux.runtime.linux.LinuxEnvironment
import org.aetherlinux.runtime.linux.PackageProfiles
import org.aetherlinux.runtime.process.JvmProcessRunner
import org.aetherlinux.runtime.proot.Binding
import org.aetherlinux.runtime.proot.GuestBindings
import org.aetherlinux.runtime.proot.ProotConfig
import org.aetherlinux.runtime.proot.ProotRuntime
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters

/**
 * Ende-zu-Ende-Test der Desktop-Sitzung ohne Attrappen: echtes Arch-Linux-ARM-
 * RootFS unter PRoot (x86_64-Host: qemu-user), `aether-desktop session` aus
 * der App-Ressource, TigerVNC, Openbox, KDE-Anwendungen – angezeigt und
 * bedient über den eigenen [RfbClient] am Unix-Socket.
 *
 * Nur aktiv mit `-Paether.e2e.dir=…` (tools/runtime-e2e, `--desktop`).
 * Fehlende Pakete des Profils „KDE-Desktop“ werden zuerst installiert; nur
 * für die Prüfung der Zwischenablage kommt xclip hinzu.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DesktopEndToEndTest {

    private class Events : RfbClient.Listener {
        val queue = LinkedBlockingQueue<String>()
        override fun onFramebufferResized(width: Int, height: Int) { queue.add("size ${width}x$height") }
        override fun onClipboard(text: String) { queue.add("clip $text") }
        override fun onDesktopResizeSupported() { queue.add("resizable") }
        override fun onResizeRejected(status: Int) { queue.add("rejected $status") }

        fun await(prefix: String, seconds: Long): String? {
            val end = System.currentTimeMillis() + seconds * 1000
            while (System.currentTimeMillis() < end) {
                val e = queue.poll(1, TimeUnit.SECONDS) ?: continue
                if (e.startsWith(prefix)) return e
            }
            return null
        }
    }

    private class Connection(val client: RfbClient, val events: Events, private val channel: SocketChannel) {
        fun close() {
            client.close()
            channel.close()
        }
    }

    private fun connect(password: String?, shm: Boolean = false): Connection {
        val channel = SocketChannel.open(UnixDomainSocketAddress.of(session.socketFile.toPath()))
        val events = Events()
        val client = RfbClient(
            Channels.newInputStream(channel), Channels.newOutputStream(channel), password, events,
            shmFile = if (shm) File(session.displayDirectory, "fb.shm") else null,
        )
        client.handshake()
        thread(isDaemon = true, name = "rfb") {
            try { client.run() } catch (_: IOException) { }
        }
        return Connection(client, events, channel)
    }

    private fun log(line: String) {
        println(line)
        File(dir, "desktop-report.md").appendText(line + "\n")
    }

    private fun screenshot(c: Connection, name: String): Int {
        val fb = c.client.framebuffer
        synchronized(fb.lock) {
            val img = BufferedImage(fb.width, fb.height, BufferedImage.TYPE_INT_RGB)
            img.setRGB(0, 0, fb.width, fb.height, fb.pixels, 0, fb.width)
            check(ImageIO.write(img, "png", File(dir, name)))
        }
        return fb.distinctColors()
    }

    /** Wartet, bis der Bildpuffer „genug“ Inhalt hat (Taskleiste, Fenster …). */
    private fun awaitColors(c: Connection, min: Int, seconds: Long): Int {
        val end = System.currentTimeMillis() + seconds * 1000
        var colors = 0
        while (System.currentTimeMillis() < end) {
            colors = c.client.framebuffer.distinctColors()
            if (colors >= min) return colors
            Thread.sleep(1000)
        }
        return colors
    }

    private fun key(c: Connection, keysym: Int) {
        c.client.sendKey(keysym, true)
        c.client.sendKey(keysym, false)
    }

    private fun type(c: Connection, text: String) {
        text.codePoints().forEach { cp ->
            when (cp) {
                '\n'.code -> key(c, Keysyms.RETURN)
                else -> key(c, Keysyms.forCodePoint(cp))
            }
            Thread.sleep(30)
        }
    }

    private fun chord(c: Connection, vararg keysyms: Int) {
        keysyms.forEach { c.client.sendKey(it, true) }
        keysyms.reversed().forEach { c.client.sendKey(it, false) }
    }

    /** Öffnet Konsole über das Openbox-Tastenkürzel Strg+Alt+T. */
    private fun openKonsole(c: Connection): Boolean {
        chord(c, Keysyms.CONTROL_L, Keysyms.ALT_L, 't'.code)
        val marker = guestFile("tmp/aether-konsole-ready")
        marker.delete()
        // Konsole startet unter qemu-user langsam: wiederholt prüfen, ob die Shell Eingaben annimmt.
        val end = System.currentTimeMillis() + 600_000
        while (System.currentTimeMillis() < end) {
            Thread.sleep(15_000)
            type(c, "touch /tmp/aether-konsole-ready\n")
            Thread.sleep(3_000)
            if (marker.exists()) return true
        }
        return false
    }

    private fun guestFile(path: String) = File(env.rootfs, path)

    @Test
    fun a_sessionStartsSecurely() {
        val sock = session.socketFile.toPath()
        val mode = Files.getPosixFilePermissions(sock).joinToString(",")
        log("- Unix-Socket ${session.socketFile.name}: Rechte $mode")
        assertEquals("OWNER_READ,OWNER_WRITE", Files.getPosixFilePermissions(sock).map { it.name }.sorted().joinToString(","))
        assertEquals(
            "OWNER_EXECUTE,OWNER_READ,OWNER_WRITE",
            Files.getPosixFilePermissions(session.displayDirectory.toPath()).map { it.name }.sorted().joinToString(","),
        )
        // Kein abstrakter X11-Socket (wäre für alle Android-Apps erreichbar).
        val abstract = File("/proc/net/unix").readLines().filter { it.contains("@/tmp/.X11-unix") }
        log("- abstrakte X11-Sockets: ${abstract.size}")
        assertTrue(abstract.toString(), abstract.isEmpty())
        // Xvnc ohne TCP-Port
        val cmdline = File("/proc").listFiles().orEmpty().mapNotNull { p ->
            runCatching { File(p, "cmdline").readText().replace('\u0000', ' ') }.getOrNull()
        }.firstOrNull { "Xvnc :" in it && session.socketFile.name in it }
        log("- Xvnc-Aufruf: ${cmdline?.substringAfter("Xvnc")?.trim()}")
        assertTrue(cmdline != null && "-rfbport -1" in cmdline && "-SecurityTypes VncAuth" in cmdline)
    }

    @Test
    fun b_wrongPasswordIsRejected() {
        val result = runCatching { connect("falsch!!").close() }
        log("- Falsches Passwort: ${result.exceptionOrNull()?.message ?: "angenommen (FEHLER)"}")
        assertTrue(result.isFailure)
        val none = runCatching { connect(null).close() }
        log("- Ohne Passwort: ${none.exceptionOrNull()?.message ?: "angenommen (FEHLER)"}")
        assertTrue(none.isFailure)
    }

    @Test
    fun c_desktopRendersResizesAndTakesInput() {
        val c = connect(session.password)
        try {
            assertEquals(1280, c.client.framebuffer.width)
            val colors = awaitColors(c, 20, 300)
            log("- Desktop gezeichnet: $colors Farben (desktop-1-start.png)")
            screenshot(c, "desktop-1-start.png")
            assertTrue("Taskleiste nicht gezeichnet", colors >= 20)

            // Dynamische Auflösung über ExtendedDesktopSize/SetDesktopSize (RandR in Xvnc)
            assertTrue("Server bietet keine Größenänderung an", c.events.await("resizable", 30) != null)
            c.client.requestDesktopSize(1024, 640)
            val resized = c.events.await("size 1024x640", 60)
            log("- Größenänderung 1280×800 → 1024×640: ${resized ?: "nicht erfolgt"}")
            assertEquals("size 1024x640", resized)
            Thread.sleep(10_000)
            screenshot(c, "desktop-2-resized.png")

            // Konsole öffnen (Openbox-Kürzel) und deutsche Zeichen tippen
            assertTrue("Konsole nimmt keine Eingaben an", openKonsole(c))
            val text = "äöüÄÖÜß@€µ{}[]|~"
            type(c, "printf '%s' '$text' > /tmp/aether-key.txt\n")
            val keyFile = guestFile("tmp/aether-key.txt")
            val end = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < end && keyFile.readTextOrNull() != text) Thread.sleep(1000)
            log("- Tastatur (Layout de): erwartet „$text“, im Gast „${keyFile.readTextOrNull()}“")
            screenshot(c, "desktop-3-konsole.png")
            assertEquals(text, keyFile.readTextOrNull())

            // Zwischenablage Android → Linux
            val toLinux = "Grüße aus Android – 😀 ok"
            c.client.sendClipboard(toLinux)
            Thread.sleep(3000)
            type(c, "xclip -o -selection clipboard > /tmp/aether-clip.txt\n")
            val clipFile = guestFile("tmp/aether-clip.txt")
            val end2 = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < end2 && clipFile.readTextOrNull() != toLinux) Thread.sleep(1000)
            log("- Zwischenablage Android → Linux: „${clipFile.readTextOrNull()}“")
            assertEquals(toLinux, clipFile.readTextOrNull())

            // Zwischenablage Linux → Android
            c.events.queue.clear()
            type(c, "printf 'Linux sagt: Größe ✓' | xclip -selection clipboard\n")
            val clip = c.events.await("clip ", 90)
            log("- Zwischenablage Linux → Android: ${clip ?: "nichts empfangen"}")
            assertEquals("clip Linux sagt: Größe ✓", clip)

            // Mausklick (rechts) auf den Desktop öffnet das Openbox-Menü
            c.client.sendPointer(0, 500, 300)
            screenshot(c, "desktop-4-before-menu.png")
        } finally {
            c.close()
        }
    }

    @Test
    fun d_stopEndsAllProcesses() {
        runBlocking { session.stop() }
        assertEquals(DesktopState.Stopped, session.state.value)
        Thread.sleep(3000)
        val left = File("/proc").listFiles().orEmpty().mapNotNull { p ->
            runCatching { File(p, "cmdline").readText().replace('\u0000', ' ') }.getOrNull()
        }.filter { it.contains(env.rootfs.path) || ("qemu-aarch64" in it && ("Xvnc" in it || "openbox" in it || "konsole" in it)) }
        log("- Nach dem Stopp verbliebene Prozesse: ${left.size}")
        assertTrue(left.joinToString("\n"), left.isEmpty())
        assertFalse(session.socketFile.exists())
        assertFalse("Passwortdatei nicht entfernt", File(session.displayDirectory, DesktopSession.PASSWORD).exists())
    }

    @Test
    fun e_audioBridgeDeliversPcm() {
        runBlocking {
            session.start(DisplayMode(800, 600, 1f), DesktopOptions(audio = true, session = DesktopSessionType.OPENBOX))
            withTimeout(10.minutes) { session.state.first { it is DesktopState.Running || it is DesktopState.Failed } }
        }
        assertTrue("Start mit Audio: ${session.state.value}", session.state.value is DesktopState.Running)
        val fifo = session.audioFifo
        val deadline = System.currentTimeMillis() + 120_000
        while (!fifo.exists() && System.currentTimeMillis() < deadline) Thread.sleep(500)
        assertTrue("audio.fifo fehlt", fifo.exists())
        // Wie AudioBridge in der App: FIFO lesen, während der Gast Ton abspielt.
        var total = 0L
        var signal = 0L
        val reader = thread {
            fifo.inputStream().use { input ->
                val buf = ByteArray(4096)
                val end = System.currentTimeMillis() + 25_000
                while (System.currentTimeMillis() < end) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    signal += (0 until n).count { buf[it].toInt() != 0 }
                }
            }
        }
        val user = GuestUsers.find(env.files, "aether")!!
        // 1 s Rauschen als s16le/48 kHz/Stereo über pacat (libpulse-Client)
        val play = runBlocking {
            env.run(
                GuestCommand.script(
                    "export XDG_RUNTIME_DIR=${DesktopSupport.GUEST_DISPLAY_DIR}/xdg; " +
                        "head -c 192000 /dev/urandom | pacat --raw --format=s16le --rate=48000 --channels=2 && pactl list short sinks",
                    user,
                ),
                3.minutes,
                listOf(Binding(session.displayDirectory.path, DesktopSupport.GUEST_DISPLAY_DIR)),
            )
        }
        reader.join(60_000)
        log("- Audio-Brücke: ${total / 1024} KiB PCM in ≈25 s gelesen, davon ${signal / 1024} KiB ≠ 0; pacat: exit ${play.exitCode} ${play.stdout.lastOrNull().orEmpty()}")
        assertTrue("pacat: ${play.stderr.takeLast(5)}", play.succeeded)
        // Mit module-suspend-on-idle fließt nur, solange gespielt wird (1 s = 192000 Byte), kein Dauerstrom.
        runBlocking { session.stop() }
        assertTrue("kein PCM-Strom aus der FIFO ($total Byte)", total >= 192_000)
        assertTrue("Ton kam nicht an ($signal Byte ≠ 0)", signal > 48_000 * 2)
        assertEquals(DesktopState.Stopped, session.state.value)
        assertFalse("FIFO nicht entfernt", fifo.exists())
    }

    /** KDE Plasma 6 (ADR-043) über denselben RFB-Client wie die App: Bild, KRunner, Konsole, Tastatur, Stopp. */
    @Test
    fun f_plasmaSessionRunsWithAppClient() {
        // KRunner sortiert nach gelernter Nutzung; ein früher gestartetes Systemeinstellungsmodul landete
        // vor „Konsole“. Nutzungsdaten der Testinstanz verwerfen, damit Enter Konsole startet.
        guestFile("home/aether/.local/share/kactivitymanagerd").deleteRecursively()
        runBlocking {
            session.start(DisplayMode(1280, 800, 1f), DesktopOptions(session = DesktopSessionType.PLASMA))
            withTimeout(10.minutes) { session.state.first { it is DesktopState.Running || it is DesktopState.Failed } }
        }
        assertTrue("Plasma-Start: ${session.state.value}", session.state.value is DesktopState.Running)
        val c = connect(session.password, shm = true)
        try {
            assertEquals(1280, c.client.framebuffer.width)
            val colors = awaitColors(c, 50, 600)
            screenshot(c, "plasma-1-start.png")
            log("- Plasma gezeichnet: $colors Farben (plasma-1-start.png)")
            assertTrue("Plasma-Oberfläche nicht gezeichnet", colors >= 50)
            Thread.sleep(30_000) // plasmashell lädt Panel und Widgets nach dem ersten Bild
            chord(c, Keysyms.ALT_L, ' '.code)
            Thread.sleep(15_000)
            type(c, "konsole")
            Thread.sleep(10_000)
            screenshot(c, "plasma-2-krunner.png")
            key(c, Keysyms.RETURN)
            val marker = guestFile("tmp/aether-plasma-ready").apply { delete() }
            val end = System.currentTimeMillis() + 600_000
            while (System.currentTimeMillis() < end && !marker.exists()) {
                Thread.sleep(15_000)
                type(c, "touch /tmp/aether-plasma-ready\n")
                Thread.sleep(3_000)
            }
            log("- Konsole über KRunner gestartet: ${marker.exists()}")
            assertTrue("Konsole nimmt keine Eingaben an", marker.exists())
            val text = "äöüÄÖÜß@€µ{}[]|~"
            type(c, "printf '%s' '$text' > /tmp/aether-plasma-key.txt\n")
            val keyFile = guestFile("tmp/aether-plasma-key.txt")
            val end2 = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < end2 && keyFile.readTextOrNull() != text) Thread.sleep(1000)
            screenshot(c, "plasma-3-konsole.png")
            log("- Plasma-Tastatur (Keysyms über EIS): erwartet „$text“, im Gast „${keyFile.readTextOrNull()}“")
            assertEquals(text, keyFile.readTextOrNull())

            // Bild über Shared Memory (ADR-045)
            log("- Shared-Memory-Rechtecke: ${c.client.shmRects}")
            assertTrue("keine Shared-Memory-Rechtecke", c.client.shmRects > 0)

            // Zwischenablage Android → Linux (Klipper)
            val toLinux = "Grüße aus Android – € 😀"
            c.client.sendClipboard(toLinux)
            Thread.sleep(5000)
            type(c, "dbus-send --session --print-reply=literal --dest=org.kde.klipper /klipper org.kde.klipper.klipper.getClipboardContents > /tmp/aether-plasma-clip.txt\n")
            val clipFile = guestFile("tmp/aether-plasma-clip.txt")
            val end3 = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < end3 && clipFile.readTextOrNull()?.trim() != toLinux) Thread.sleep(1000)
            log("- Plasma-Zwischenablage Android → Linux: „${clipFile.readTextOrNull()?.trim()}“")
            assertEquals(toLinux, clipFile.readTextOrNull()?.trim())

            // Zwischenablage Linux → Android
            c.events.queue.clear()
            // Ohne --print-reply übernimmt Klipper den Text nicht (auf dem Test-Host beobachtet)
            type(c, "dbus-send --session --print-reply --dest=org.kde.klipper /klipper org.kde.klipper.klipper.setClipboardContents string:'Linux sagt: Größe €'; echo rc=$? > /tmp/aether-plasma-set.txt\n")
            val clip = c.events.await("clip ", 120)
            if (clip == null) {
                type(c, "dbus-send --session --print-reply=literal --dest=org.kde.klipper /klipper org.kde.klipper.klipper.getClipboardContents > /tmp/aether-plasma-clip2.txt\n")
                Thread.sleep(20_000)
            }
            log("- Plasma-Zwischenablage Linux → Android: ${clip ?: "nichts empfangen (dbus-send: ${guestFile("tmp/aether-plasma-set.txt").readTextOrNull()?.trim()}, Klipper: ${guestFile("tmp/aether-plasma-clip2.txt").readTextOrNull()?.trim()})"}")
            assertEquals("clip Linux sagt: Größe €", clip)

            // Dynamische Auflösung: SetDesktopSize → kscreen-doctor → KWin-Modus
            assertTrue("Brücke bietet keine Größenänderung an", c.client.desktopResizeSupported)
            c.client.requestDesktopSize(1024, 640)
            val resized = c.events.await("size 1024x640", 240)
            log("- Plasma-Größenänderung 1280×800 → 1024×640: ${resized ?: "nicht erfolgt"}")
            assertEquals("size 1024x640", resized)
            val colors2 = awaitColors(c, 50, 120)
            screenshot(c, "plasma-4-resized.png")
            log("- nach Größenänderung gezeichnet: $colors2 Farben (plasma-4-resized.png)")

            // App-Start aus der App (ADR-047): Auftragsdatei → aether-desktop → gio launch in der Sitzung
            assertFalse("ungültige ID angenommen", session.requestLaunch("../x.desktop"))
            assertTrue("Startanforderung abgelehnt", session.requestLaunch("org.kde.kate.desktop"))
            fun kateRunning() = File("/proc").listFiles().orEmpty().any { d ->
                d.name.all(Char::isDigit) && runCatching { File(d, "cmdline").readText().contains("/usr/bin/kate") }.getOrDefault(false)
            }
            val end4 = System.currentTimeMillis() + 180_000
            while (System.currentTimeMillis() < end4 && !kateRunning()) Thread.sleep(2000)
            log("- Kate über Startanforderung gestartet: ${kateRunning()}; Startprotokoll: ${session.launchLog("org.kde.kate.desktop")?.takeLast(2)}")
            assertTrue("Kate läuft nicht", kateRunning())
        } finally {
            c.close()
        }
        val started = System.currentTimeMillis()
        runBlocking { session.stop() }
        log("- Plasma beendet nach ${(System.currentTimeMillis() - started) / 1000} s")
        assertEquals(DesktopState.Stopped, session.state.value)
        assertFalse(session.socketFile.exists())
    }

    companion object {
        private val dir: String? = System.getProperty("aether.e2e.dir")
        private lateinit var env: LinuxEnvironment
        private lateinit var session: DesktopSession
        private lateinit var scope: CoroutineScope

        private fun File.readTextOrNull(): String? = if (isFile) readText() else null

        @JvmStatic
        @BeforeClass
        fun startSession() {
            assumeTrue("E2E nur mit -Paether.e2e.dir", dir != null)
            env = environment(File(dir!!).absoluteFile)
            runBlocking { ensurePackages() }
            val user: GuestUser = GuestUsers.find(env.files, "aether") ?: error("Benutzer aether fehlt im RootFS")
            normalizeOwnership(File(env.rootfs, "home/${user.name}"))
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            // kurzer Pfad wie in der App (filesDir/d/<id>)
            val display = Files.createTempDirectory("ad").toFile()
            session = DesktopSession(env, display, user, scope)
            File(dir, "desktop-report.md").writeText("# Desktop-E2E\n\n")
            val started = System.currentTimeMillis()
            runBlocking {
                session.start(DisplayMode(1280, 800, 1f), DesktopOptions(session = DesktopSessionType.OPENBOX))
                withTimeout(10.minutes) { session.state.first { it is DesktopState.Running || it is DesktopState.Failed } }
            }
            val state = session.state.value
            File(dir, "desktop-report.md").appendText(
                "- Sitzungsstart: $state nach ${(System.currentTimeMillis() - started) / 1000} s\n",
            )
            check(state is DesktopState.Running) { "Start fehlgeschlagen: $state\n${session.log.value.takeLast(30).joinToString("\n")}" }
        }

        @JvmStatic
        @AfterClass
        fun stopSession() {
            if (dir == null) return
            runBlocking { session.stop() }
            File(dir, "desktop-session.log").writeText(session.log.value.joinToString("\n"))
            listOf("session.log", "xvnc.log").forEach { name ->
                File(session.displayDirectory, name).takeIf { it.isFile }?.copyTo(File(dir, "desktop-$name"), overwrite = true)
            }
            scope.cancel()
        }

        /**
         * Nur Host-Test als root: `useradd` hat hier echte Besitzer (uid 1001) gesetzt. Auf dem
         * Gerät gehört jede Datei der App-UID, unter der PRoot läuft. Programme, die ihre
         * Capabilities abgeben (pulseaudio), kämen sonst als echter root ohne DAC-Override
         * nicht mehr in das 0700-Home. Hergestellt wird der Gerätezustand: alles gehört dem
         * Host-Benutzer.
         */
        private fun normalizeOwnership(home: File) {
            if (System.getProperty("user.name") != "root" || !home.isDirectory) return
            val exit = ProcessBuilder("chown", "-R", "0:0", home.path).inheritIO().start().waitFor()
            check(exit == 0) { "chown $home: $exit" }
        }

        private suspend fun ensurePackages() {
            val packages = PackageProfiles.DESKTOP.packages + PackageProfiles.DESKTOP_AUDIO.packages + "xclip"
            if (!env.run(GuestCommand.script("pacman -Q ${packages.joinToString(" ")}"), 5.minutes).succeeded) {
                val install = env.run(GuestCommand.script(PackageProfiles.installScript(packages)), 3.hours)
                check(install.succeeded) { "Installation:\n${(install.stdout + install.stderr).takeLast(30).joinToString("\n")}" }
            }
        }

        private fun environment(base: File): LinuxEnvironment {
            val prop = { k: String -> File(System.getProperty("aether.e2e.$k") ?: error("aether.e2e.$k fehlt")) }
            val config = ProotConfig(
                prootExecutable = prop("proot"),
                loaderExecutable = prop("loader"),
                tmpDirectory = File(base, "proot-tmp").apply { mkdirs() },
                qemuExecutable = System.getProperty("aether.e2e.qemu")?.let(::File),
            )
            val extraBindings = System.getProperty("aether.e2e.cabundle")?.let {
                listOf(Binding(it, "/etc/ssl/certs/ca-certificates.crt"))
            }.orEmpty()
            val proxy = listOf("https_proxy", "HTTPS_PROXY").mapNotNull { k -> System.getenv(k)?.let { k to it } }.toMap()
            return LinuxEnvironment(
                rootfs = RootfsLayout(File(base, "instance/rootfs")).root.absoluteFile,
                stateDirectory = File(base, "instance/state"),
                runtime = ProotRuntime(config),
                runner = JvmProcessRunner(DefaultDispatcherProvider),
                host = object : HostEnvironment {
                    override fun nameservers() =
                        File("/etc/resolv.conf").readLines().filter { it.startsWith("nameserver") }.map { it.substringAfter("nameserver").trim() }
                    override fun facts() = GuestBindings.HostFacts(
                        Runtime.getRuntime().availableProcessors(),
                        File("/proc/uptime").readText().substringBefore('.').toLong(),
                        System.getProperty("os.version"),
                    )
                },
                extraBindings = extraBindings,
                extraEnvironment = proxy,
            )
        }
    }
}
