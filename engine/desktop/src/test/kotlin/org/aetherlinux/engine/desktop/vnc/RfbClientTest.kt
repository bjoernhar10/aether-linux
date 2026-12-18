package org.aetherlinux.engine.desktop.vnc

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Protokolltest gegen einen minimalen RFB-Server im Testprozess. */
class RfbClientTest {

    /**
     * Verbindung über Loopback-Sockets (PipedStreams brechen ab, sobald der
     * zuletzt lesende Thread endet – hier lesen mehrere Threads nacheinander).
     */
    private class Pipe {
        private val listener = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        private val clientSocket = Socket(InetAddress.getLoopbackAddress(), listener.localPort)
        private val serverSocket = listener.accept().also { listener.close() }
        val clientIn: InputStream = clientSocket.getInputStream()
        val clientOut: OutputStream = clientSocket.getOutputStream()
        val serverOut = DataOutputStream(serverSocket.getOutputStream())
        val server = DataInputStream(serverSocket.getInputStream())
    }

    private class Recorder : RfbClient.Listener {
        val events = LinkedBlockingQueue<String>()
        override fun onFramebufferResized(width: Int, height: Int) { events.add("size ${width}x$height") }
        override fun onFrame(dirty: RfbClient.Rect) { events.add("frame ${dirty.x},${dirty.y} ${dirty.width}x${dirty.height}") }
        override fun onClipboard(text: String) { events.add("clip $text") }
        override fun onDesktopResizeSupported() { events.add("resizable") }
        override fun onBell() { events.add("bell") }
        fun next(): String = events.poll(5, TimeUnit.SECONDS) ?: error("kein Ereignis")
    }

    /** Server-Seite des Handshakes mit VNC-Auth; liefert die Kodierungen des Clients. */
    private fun serverHandshake(p: Pipe, password: String, width: Int, height: Int): List<Int> {
        p.serverOut.write("RFB 003.008\n".toByteArray()); p.serverOut.flush()
        val version = ByteArray(12).also { p.server.readFully(it) }
        assertEquals("RFB 003.008\n", String(version))
        p.serverOut.writeByte(1); p.serverOut.writeByte(2); p.serverOut.flush()
        assertEquals(2, p.server.readUnsignedByte())
        val challenge = ByteArray(16) { it.toByte() }
        p.serverOut.write(challenge); p.serverOut.flush()
        val response = ByteArray(16).also { p.server.readFully(it) }
        assertArrayEquals("DES-Antwort", VncAuth.response(challenge, password), response)
        p.serverOut.writeInt(0)
        p.serverOut.flush()
        assertEquals(1, p.server.readUnsignedByte()) // shared
        p.serverOut.writeShort(width); p.serverOut.writeShort(height)
        p.serverOut.write(ByteArray(16)); p.serverOut.writeInt(4); p.serverOut.write("test".toByteArray()); p.serverOut.flush()
        // SetPixelFormat
        assertEquals(0, p.server.readUnsignedByte()); p.server.skipBytes(3)
        assertEquals(32, p.server.readUnsignedByte()); p.server.skipBytes(15)
        // SetEncodings
        assertEquals(2, p.server.readUnsignedByte()); p.server.skipBytes(1)
        val encodings = List(p.server.readUnsignedShort()) { p.server.readInt() }
        // erste, nicht-inkrementelle Update-Anfrage
        assertEquals(3, p.server.readUnsignedByte()); assertEquals(0, p.server.readUnsignedByte())
        p.server.skipBytes(8)
        return encodings
    }

    private fun connect(p: Pipe, rec: Recorder, password: String = "geheim12", shm: java.io.File? = null): Pair<RfbClient, Thread> {
        val client = RfbClient(p.clientIn, p.clientOut, password, rec, shmFile = shm)
        val ready = CountDownLatch(1)
        val t = thread {
            client.handshake()
            ready.countDown()
            try { client.run() } catch (_: java.io.IOException) { }
        }
        return client to t.also { ready.await(5, TimeUnit.SECONDS) }
    }

    @Test
    fun `Shared-Memory-Rechtecke lesen Pixel aus der gemeinsamen Datei`() {
        val w = 1920
        val h = 1200
        val shm = java.io.File.createTempFile("fbshm", ".shm").apply { deleteOnExit() }
        // Wie die Brücke: B,G,R,0xFF je Pixel (Little-Endian-ARGB), Zeilenlänge = Bildbreite
        val bytes = ByteArray(w * h * 4)
        for (i in 0 until w * h) {
            bytes[i * 4] = (i and 0xFF).toByte(); bytes[i * 4 + 1] = 0x22; bytes[i * 4 + 2] = 0x33; bytes[i * 4 + 3] = 0xFF.toByte()
        }
        shm.writeBytes(bytes)
        val p = Pipe()
        val rec = Recorder()
        var encodings: List<Int> = emptyList()
        val server = thread { encodings = serverHandshake(p, "geheim12", w, h) }
        val (client, _) = connect(p, rec, shm = shm)
        server.join(5000)
        assertEquals("size ${w}x$h", rec.next())
        assertEquals(RfbClient.ENC_AETHER_SHM, encodings.first())
        fun update(encoding: Int) = p.serverOut.apply {
            writeByte(0); writeByte(0); writeShort(1)
            writeShort(0); writeShort(0); writeShort(w); writeShort(h); writeInt(encoding)
            if (encoding == RfbClient.ENC_RAW) write(bytes)
            flush()
        }
        // Laufzeit wird hier nicht gemessen: die Pipe des Tests dominiert jede Zeitmessung
        repeat(3) { update(RfbClient.ENC_AETHER_SHM); assertEquals("frame 0,0 ${w}x$h", rec.next()); p.server.skipBytes(10) }
        assertEquals(0xFF332200.toInt() or 7, client.framebuffer.pixel(7, 0))
        assertEquals(3L, client.shmRects)
        client.close()
    }

    @Test
    fun `Handshake, Raw, CopyRect und ZRLE ergeben den erwarteten Bildpuffer`() {
        val p = Pipe()
        val rec = Recorder()
        var encodings: List<Int> = emptyList()
        val server = thread { encodings = serverHandshake(p, "geheim12", 128, 64) }
        val (client, _) = connect(p, rec)
        server.join(5000)
        assertEquals("size 128x64", rec.next())
        assertTrue(RfbClient.ENC_ZRLE in encodings && RfbClient.ENC_EXTENDED_DESKTOP_SIZE in encodings)

        // Raw 2×1: rot, grün (B,G,R,X)
        p.serverOut.apply {
            writeByte(0); writeByte(0); writeShort(3)
            writeShort(0); writeShort(0); writeShort(2); writeShort(1); writeInt(0)
            write(byteArrayOf(0, 0, 0xff.toByte(), 0, 0, 0xff.toByte(), 0, 0))
            // CopyRect: (0,0,2×1) → (10,10)
            writeShort(10); writeShort(10); writeShort(2); writeShort(1); writeInt(1); writeShort(0); writeShort(0)
            // ZRLE 70×2 an (20,20): Kachel 1 (64×2) einfarbig blau, Kachel 2 (6×2) Plain-RLE weiß
            writeShort(20); writeShort(20); writeShort(70); writeShort(2); writeInt(16)
            val raw = ByteArrayOutputStream().apply {
                write(1); write(byteArrayOf(0xff.toByte(), 0, 0)) // solid, CPIXEL B,G,R = blau
                write(128); write(byteArrayOf(0xff.toByte(), 0xff.toByte(), 0xff.toByte())); write(11) // RLE: 12 Pixel weiß
            }.toByteArray()
            val z = Deflater().run {
                setInput(raw)
                val buf = ByteArray(256)
                val n = deflate(buf, 0, buf.size, Deflater.SYNC_FLUSH)
                buf.copyOf(n)
            }
            writeInt(z.size); write(z)
            flush()
        }
        assertEquals("frame 0,0 90x22", rec.next())
        val fb = client.framebuffer
        assertEquals(0xFFFF0000.toInt(), fb.pixel(0, 0))
        assertEquals(0xFF00FF00.toInt(), fb.pixel(1, 0))
        assertEquals(0xFFFF0000.toInt(), fb.pixel(10, 10))
        assertEquals(0xFF0000FF.toInt(), fb.pixel(20, 20))
        assertEquals(0xFF0000FF.toInt(), fb.pixel(83, 21))
        assertEquals(0xFFFFFFFF.toInt(), fb.pixel(84, 20))
        assertEquals(0xFFFFFFFF.toInt(), fb.pixel(89, 21))
        client.close()
    }

    @Test
    fun `ExtendedDesktopSize, SetDesktopSize, Tasten, Zeiger und Zwischenablage`() {
        val p = Pipe()
        val rec = Recorder()
        val server = thread { serverHandshake(p, "pw", 800, 600) }
        val (client, _) = connect(p, rec, "pw")
        server.join(5000)
        assertEquals("size 800x600", rec.next())

        // Server meldet ExtendedDesktopSize (Grund 0, Status 0), ein Bildschirm mit Id 7
        p.serverOut.apply {
            writeByte(0); writeByte(0); writeShort(1)
            writeShort(0); writeShort(0); writeShort(800); writeShort(600); writeInt(-308)
            writeByte(1); write(ByteArray(3)); writeInt(7); writeShort(0); writeShort(0); writeShort(800); writeShort(600); writeInt(0)
            flush()
        }
        assertEquals("resizable", rec.next())
        assertEquals(3, p.server.readUnsignedByte()); p.server.skipBytes(9) // inkrementelle Anfrage

        client.requestDesktopSize(1280, 720)
        assertEquals(251, p.server.readUnsignedByte()); p.server.skipBytes(1)
        assertEquals(1280, p.server.readUnsignedShort()); assertEquals(720, p.server.readUnsignedShort())
        assertEquals(1, p.server.readUnsignedByte()); p.server.skipBytes(1)
        assertEquals(7, p.server.readInt()); p.server.skipBytes(4)
        assertEquals(1280, p.server.readUnsignedShort()); assertEquals(720, p.server.readUnsignedShort()); p.server.skipBytes(4)

        client.sendKey(Keysyms.forCodePoint('€'.code), true)
        assertEquals(4, p.server.readUnsignedByte()); assertEquals(1, p.server.readUnsignedByte()); p.server.skipBytes(2)
        assertEquals(0x010020AC, p.server.readInt())

        client.sendPointer(4, 5000, -3) // rechte Taste, Koordinaten werden begrenzt
        assertEquals(5, p.server.readUnsignedByte()); assertEquals(4, p.server.readUnsignedByte())
        assertEquals(799, p.server.readUnsignedShort()); assertEquals(0, p.server.readUnsignedShort())

        // Extended Clipboard: Server sendet Caps → Client antwortet mit Caps
        fun serverExt(flags: Int, body: ByteArray = ByteArray(0)) = p.serverOut.apply {
            writeByte(3); write(ByteArray(3)); writeInt(-(4 + body.size)); writeInt(flags); write(body); flush()
        }
        serverExt((1 shl 24) or 1, byteArrayOf(0, 0, 0x10, 0))
        assertEquals(6, p.server.readUnsignedByte()); p.server.skipBytes(3)
        val len = -p.server.readInt()
        val flags = p.server.readInt(); p.server.skipBytes(len - 4)
        assertTrue("Caps + Text", flags and (1 shl 24) != 0 && flags and 1 != 0)

        // Android → Linux: notify, Server fragt an, Client liefert UTF-8
        client.sendClipboard("Grüße €")
        assertEquals(6, p.server.readUnsignedByte()); p.server.skipBytes(3); assertEquals(-4, p.server.readInt())
        assertEquals((1 shl 27) or 1, p.server.readInt())
        serverExt((1 shl 25) or 1)
        assertEquals(6, p.server.readUnsignedByte()); p.server.skipBytes(3)
        val provideLen = -p.server.readInt()
        assertEquals((1 shl 28) or 1, p.server.readInt())
        val compressed = ByteArray(provideLen - 4).also { p.server.readFully(it) }
        val inflated = java.util.zip.Inflater().run { setInput(compressed); val b = ByteArray(256); b.copyOf(inflate(b)) }
        assertEquals("Grüße €\u0000", String(inflated, 4, inflated.size - 4, Charsets.UTF_8))

        // Linux → Android: provide
        val text = "Hallo\r\nWelt ß\u0000".toByteArray(Charsets.UTF_8)
        val body = ByteArrayOutputStream().apply { DataOutputStream(this).apply { writeInt(text.size); write(text) } }.toByteArray()
        val z = Deflater().run { setInput(body); finish(); val b = ByteArray(256); b.copyOf(deflate(b)) }
        serverExt((1 shl 28) or 1, z)
        assertEquals("clip Hallo\nWelt ß", rec.next())

        p.serverOut.writeByte(2); p.serverOut.flush()
        assertEquals("bell", rec.next())
        client.close()
    }

    @Test
    fun `VNC-Passwortdatei entspricht vncpasswd -f`() {
        // Referenz: printf 'aether' | vncpasswd -f | xxd -p (TigerVNC 1.16.2 im Arch-Gast)
        val expected = REFERENCE_PASSWD_HEX.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertArrayEquals(expected, VncAuth.obfuscatedPasswordFile("aether"))
        val random = VncAuth.randomPassword()
        assertEquals(8, random.length)
    }

    @Test
    fun `Keysyms für deutsche Zeichen und Sondertasten`() {
        assertEquals(0xe4, Keysyms.forCodePoint('ä'.code))
        assertEquals(0xdf, Keysyms.forCodePoint('ß'.code))
        assertEquals('@'.code, Keysyms.forCodePoint('@'.code))
        assertEquals(0x010020AC, Keysyms.forCodePoint('€'.code))
        assertEquals(Keysyms.RETURN, Keysyms.forCodePoint('\n'.code))
        assertEquals(Keysyms.F1 + 11, Keysyms.special(Keysyms.Android.F12))
        assertEquals(Keysyms.ESCAPE, Keysyms.special(Keysyms.Android.ESCAPE))
        assertEquals(null, Keysyms.modifier(Keysyms.Android.ALT_RIGHT))
        assertEquals(Keysyms.SUPER_L, Keysyms.modifier(Keysyms.Android.META_LEFT))
    }

    private companion object {
        const val REFERENCE_PASSWD_HEX = "babb224907e3f164"
    }

    @Test
    fun `Rechteck ausserhalb des Bildpuffers ist ein Protokollfehler`() {
        listOf(
            // Raw 4×1 an (126,0) in 128×64 – ragt über den rechten Rand
            { o: DataOutputStream -> o.writeShort(126); o.writeShort(0); o.writeShort(4); o.writeShort(1); o.writeInt(0); o.write(ByteArray(16)) },
            // CopyRect mit Quelle außerhalb
            { o: DataOutputStream -> o.writeShort(0); o.writeShort(0); o.writeShort(8); o.writeShort(8); o.writeInt(1); o.writeShort(200); o.writeShort(0) },
            // ZRLE mit absurder Datenlänge (würde 2 GiB allozieren)
            { o: DataOutputStream -> o.writeShort(0); o.writeShort(0); o.writeShort(8); o.writeShort(8); o.writeInt(16); o.writeInt(Int.MAX_VALUE) },
            // Zeiger 4000×4000
            { o: DataOutputStream -> o.writeShort(0); o.writeShort(0); o.writeShort(4000); o.writeShort(4000); o.writeInt(RfbClient.ENC_CURSOR) },
        ).forEach { rect ->
            val p = Pipe()
            val rec = Recorder()
            val server = thread { serverHandshake(p, "pw", 128, 64) }
            val client = RfbClient(p.clientIn, p.clientOut, "pw", rec)
            var error: Throwable? = null
            val t = thread {
                try {
                    client.handshake(); client.run()
                } catch (e: Throwable) {
                    error = e
                }
            }
            server.join(5000)
            assertEquals("size 128x64", rec.next())
            p.serverOut.apply { writeByte(0); writeByte(0); writeShort(1); rect(this); flush() }
            t.join(5000)
            assertTrue("erwartet IOException, war $error", error is java.io.IOException)
            client.close()
        }
    }
}
