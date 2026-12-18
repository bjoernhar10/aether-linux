package org.aetherlinux.engine.desktop.vnc

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.nio.channels.FileChannel
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * RFB-Client (RFB 3.8, RFC 6143) für TigerVNC, ohne Android-Abhängigkeiten.
 *
 * Unterstützt: VNC-Authentifizierung und „None“, Raw, CopyRect, ZRLE,
 * DesktopSize/ExtendedDesktopSize (dynamische Auflösung über SetDesktopSize),
 * LastRect, Cursor (lokal gezeichneter Zeiger), Zwischenablage klassisch
 * (Latin-1) und als „Extended Clipboard“ (UTF-8), mit [shmFile] die private
 * Shared-Memory-Kodierung der Plasma-Brücke (ADR-045): Pixel liegen in einer
 * gemeinsamen Datei, über den Socket kommen nur die Rechtecke.
 *
 * Ablauf: [handshake] auf einem Hintergrund-Thread, danach [run] (blockiert
 * bis zur Trennung). Senden ([sendKey], [sendPointer] …) ist threadsicher.
 */
class RfbClient(
    input: InputStream,
    output: OutputStream,
    private val password: String?,
    private val listener: Listener,
    encodings: List<Int> = DEFAULT_ENCODINGS,
    /** Gemeinsamer Bildpuffer der Plasma-Brücke (`fb.shm` neben dem Socket); null = nur Socket. */
    private val shmFile: File? = null,
) : Closeable {
    private val encodings = if (shmFile != null) listOf(ENC_AETHER_SHM) + encodings else encodings
    private var shm: IntBuffer? = null
    private var shmBytes = 0L

    /** Rechtecke, die über Shared Memory kamen (Diagnose, Tests). */
    @Volatile var shmRects = 0L
        private set

    interface Listener {
        fun onFramebufferResized(width: Int, height: Int) {}
        /** Ein vollständiges FramebufferUpdate wurde angewandt; [dirty] = Vereinigung der Rechtecke. */
        fun onFrame(dirty: Rect) {}
        fun onCursor(cursor: RemoteCursor) {}
        fun onClipboard(text: String) {}
        fun onBell() {}
        /** Der Server kann seine Größe auf Wunsch ändern (ExtendedDesktopSize). */
        fun onDesktopResizeSupported() {}
        fun onResizeRejected(status: Int) {}
    }

    data class Rect(val x: Int, val y: Int, val width: Int, val height: Int) {
        fun union(o: Rect?): Rect {
            if (o == null) return this
            val x0 = minOf(x, o.x)
            val y0 = minOf(y, o.y)
            return Rect(x0, y0, maxOf(x + width, o.x + o.width) - x0, maxOf(y + height, o.y + o.height) - y0)
        }
    }

    /** Zeigerbild in ARGB (transparente Pixel: Alpha 0). */
    class RemoteCursor(val width: Int, val height: Int, val hotX: Int, val hotY: Int, val pixels: IntArray)

    private val inp = DataInputStream(BufferedInputStream(input, 1 shl 18))
    private val out = DataOutputStream(BufferedOutputStream(output, 1 shl 16))
    private val writeLock = Any()
    private val zrle = Inflater()
    private val zrleBuffer = ZlibBuffer(zrle)

    @Volatile var closed = false
        private set

    lateinit var framebuffer: Framebuffer
        private set
    var desktopName: String = ""
        private set

    @Volatile var desktopResizeSupported = false
        private set

    @Volatile private var extendedClipboard = false
    @Volatile private var localClipboard: String? = null
    private var screenId = 0L
    private var screenFlags = 0L

    /** Protokollversion, Sicherheit, ClientInit/ServerInit, Pixelformat und Kodierungen. */
    fun handshake() {
        val version = ByteArray(12)
        inp.readFully(version)
        val text = String(version, Charsets.US_ASCII)
        if (!text.startsWith("RFB 003.")) throw IOException("kein RFB-Server: ${text.trim()}")
        val minor = text.substring(8, 11).toIntOrNull() ?: 0
        if (minor < 8) throw IOException("RFB 3.8 erforderlich, Server bietet ${text.trim()}")
        write { it.write("RFB 003.008\n".toByteArray(Charsets.US_ASCII)) }

        val count = inp.readUnsignedByte()
        if (count == 0) throw IOException("Server lehnt ab: ${readString()}")
        val types = ByteArray(count).also { inp.readFully(it) }.map { it.toInt() and 0xFF }
        when {
            SECURITY_VNC in types && password != null -> {
                write { it.writeByte(SECURITY_VNC) }
                val challenge = ByteArray(16).also { inp.readFully(it) }
                write { it.write(VncAuth.response(challenge, password)) }
            }
            SECURITY_NONE in types -> write { it.writeByte(SECURITY_NONE) }
            else -> throw IOException("keine unterstützte Sicherheitsart: $types")
        }
        if (inp.readInt() != 0) throw IOException("Authentifizierung fehlgeschlagen: ${readString()}")

        write { it.writeByte(1) } // ClientInit: geteilte Sitzung
        val width = inp.readUnsignedShort()
        val height = inp.readUnsignedShort()
        inp.skipBytes(16) // Pixelformat des Servers: wird durch SetPixelFormat ersetzt
        desktopName = readString()
        framebuffer = Framebuffer(width, height)

        write {
            // SetPixelFormat: 32 bpp, Tiefe 24, Little Endian, True Color, R<<16 G<<8 B
            it.writeByte(0); it.write(ByteArray(3))
            it.writeByte(32); it.writeByte(24); it.writeByte(0); it.writeByte(1)
            it.writeShort(255); it.writeShort(255); it.writeShort(255)
            it.writeByte(16); it.writeByte(8); it.writeByte(0)
            it.write(ByteArray(3))
            // SetEncodings
            it.writeByte(2); it.writeByte(0); it.writeShort(encodings.size)
            encodings.forEach(it::writeInt)
        }
        listener.onFramebufferResized(width, height)
        requestUpdate(incremental = false)
    }

    /** Liest Servernachrichten bis zur Trennung. Wirft bei Protokollfehlern. */
    fun run() {
        try {
            while (!closed) {
                when (val type = inp.readUnsignedByte()) {
                    0 -> {
                        readFramebufferUpdate()
                        requestUpdate(incremental = true)
                    }
                    1 -> { // SetColourMapEntries (bei True Color unerwartet): überspringen
                        inp.skipBytes(1); inp.readUnsignedShort()
                        inp.skipBytes(inp.readUnsignedShort() * 6)
                    }
                    2 -> listener.onBell()
                    3 -> readServerCutText()
                    150 -> Unit // EndOfContinuousUpdates
                    else -> throw IOException("unbekannte Servernachricht $type")
                }
            }
        } catch (e: IOException) {
            if (!closed) throw e
        } finally {
            zrle.end()
        }
    }

    // ---- Eingabe -------------------------------------------------------------------------

    fun sendKey(keysym: Int, down: Boolean) = write {
        it.writeByte(4); it.writeByte(if (down) 1 else 0); it.writeShort(0); it.writeInt(keysym)
    }

    /** [buttons]: Bit 0 links, 1 Mitte, 2 rechts, 3/4 Rad hoch/runter, 5/6 Rad links/rechts. */
    fun sendPointer(buttons: Int, x: Int, y: Int) {
        val fb = framebuffer
        write {
            it.writeByte(5); it.writeByte(buttons and 0xFF)
            it.writeShort(x.coerceIn(0, fb.width - 1)); it.writeShort(y.coerceIn(0, fb.height - 1))
        }
    }

    /** Lokale Zwischenablage hat sich geändert (Android → Linux). */
    fun sendClipboard(text: String) {
        localClipboard = text
        if (extendedClipboard) {
            write { writeExtendedClipboard(it, EXT_NOTIFY or EXT_TEXT, ByteArray(0)) }
        } else {
            val latin1 = text.replace("\r\n", "\n").map { c -> if (c.code < 256) c else '?' }.joinToString("")
            val bytes = latin1.toByteArray(Charsets.ISO_8859_1)
            write { it.writeByte(6); it.write(ByteArray(3)); it.writeInt(bytes.size); it.write(bytes) }
        }
    }

    /** Wunschgröße des Desktops (SetDesktopSize); nur wirksam, wenn [desktopResizeSupported]. */
    fun requestDesktopSize(width: Int, height: Int) {
        if (!desktopResizeSupported) return
        val w = width.coerceIn(MIN_SIZE, MAX_SIZE)
        val h = height.coerceIn(MIN_SIZE, MAX_SIZE)
        write {
            it.writeByte(251); it.writeByte(0); it.writeShort(w); it.writeShort(h)
            it.writeByte(1); it.writeByte(0)
            it.writeInt(screenId.toInt()); it.writeShort(0); it.writeShort(0)
            it.writeShort(w); it.writeShort(h); it.writeInt(screenFlags.toInt())
        }
    }

    override fun close() {
        closed = true
        try { inp.close() } catch (_: java.io.IOException) { }
        try { out.close() } catch (_: java.io.IOException) { }
    }

    // ---- Servernachrichten ------------------------------------------------------------------

    private fun readFramebufferUpdate() {
        inp.skipBytes(1)
        val count = inp.readUnsignedShort()
        var dirty: Rect? = null
        for (i in 0 until count) {
            val x = inp.readUnsignedShort()
            val y = inp.readUnsignedShort()
            val w = inp.readUnsignedShort()
            val h = inp.readUnsignedShort()
            val encoding = inp.readInt()
            if (encoding == ENC_RAW || encoding == ENC_COPYRECT || encoding == ENC_ZRLE || encoding == ENC_AETHER_SHM) checkBounds(x, y, w, h)
            when (encoding) {
                ENC_RAW -> { readRaw(x, y, w, h); dirty = Rect(x, y, w, h).union(dirty) }
                ENC_AETHER_SHM -> { readShm(x, y, w, h); dirty = Rect(x, y, w, h).union(dirty) }
                ENC_COPYRECT -> {
                    val sx = inp.readUnsignedShort()
                    val sy = inp.readUnsignedShort()
                    checkBounds(sx, sy, w, h)
                    synchronized(framebuffer.lock) { framebuffer.copyRect(sx, sy, x, y, w, h) }
                    dirty = Rect(x, y, w, h).union(dirty)
                }
                ENC_ZRLE -> { readZrle(x, y, w, h); dirty = Rect(x, y, w, h).union(dirty) }
                ENC_DESKTOP_SIZE -> resizeFramebuffer(w, h)
                ENC_EXTENDED_DESKTOP_SIZE -> readExtendedDesktopSize(reason = x, status = y, w, h)
                ENC_CURSOR -> readCursor(x, y, w, h)
                ENC_LAST_RECT -> break
                else -> throw IOException("nicht angeforderte Kodierung $encoding")
            }
        }
        dirty?.let(listener::onFrame)
    }

    /** Rechtecke außerhalb des Bildpuffers würden fremde Zeilen überschreiben oder abstürzen. */
    private fun checkBounds(x: Int, y: Int, w: Int, h: Int) {
        val fb = framebuffer
        if (x + w > fb.width || y + h > fb.height) throw IOException("Rechteck ${w}x$h+$x+$y außerhalb ${fb.width}x${fb.height}")
    }

    private fun resizeFramebuffer(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        framebuffer.resize(w, h)
        listener.onFramebufferResized(w, h)
        // Nach einer Größenänderung den ganzen Inhalt neu anfordern.
        requestUpdate(incremental = false)
    }

    private fun readExtendedDesktopSize(reason: Int, status: Int, w: Int, h: Int) {
        val screens = inp.readUnsignedByte()
        inp.skipBytes(3)
        for (s in 0 until screens) {
            val id = inp.readInt().toLong() and 0xFFFFFFFFL
            inp.skipBytes(8)
            val flags = inp.readInt().toLong() and 0xFFFFFFFFL
            if (s == 0) { screenId = id; screenFlags = flags }
        }
        if (!desktopResizeSupported) {
            desktopResizeSupported = true
            listener.onDesktopResizeSupported()
        }
        // reason 1 = Antwort auf unsere Anfrage; status ≠ 0 = abgelehnt
        if (reason == 1 && status != 0) {
            listener.onResizeRejected(status)
            return
        }
        if (w != framebuffer.width || h != framebuffer.height) resizeFramebuffer(w, h)
    }

    private val rowBuffer = ByteArray(4 * MAX_SIZE)

    private fun readRaw(x: Int, y: Int, w: Int, h: Int) {
        val fb = framebuffer
        for (row in 0 until h) {
            inp.readFully(rowBuffer, 0, w * 4)
            synchronized(fb.lock) {
                var o = (y + row) * fb.width + x
                var i = 0
                repeat(w) {
                    fb.pixels[o++] = OPAQUE or ((rowBuffer[i + 2].toInt() and 0xFF) shl 16) or
                        ((rowBuffer[i + 1].toInt() and 0xFF) shl 8) or (rowBuffer[i].toInt() and 0xFF)
                    i += 4
                }
            }
        }
    }

    /**
     * Pixel aus dem gemeinsamen Puffer (Zeilenlänge = Bildbreite, ARGB als Little-Endian-Int).
     * Die Brücke schreibt erst wieder, nachdem dieses Update gelesen und ein neues angefordert ist.
     */
    private fun readShm(x: Int, y: Int, w: Int, h: Int) {
        val file = shmFile ?: throw IOException("Shared-Memory-Rechteck ohne Puffer")
        val fb = framebuffer
        val need = fb.width.toLong() * fb.height * 4
        var buf = shm
        if (buf == null || shmBytes != need) {
            if (file.length() < need) throw IOException("Shared-Memory-Puffer zu klein: ${file.length()} < $need")
            buf = RandomAccessFile(file, "r").use { raf ->
                raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, need).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
            }
            shm = buf
            shmBytes = need
        }
        synchronized(fb.lock) {
            for (row in y until y + h) {
                val o = row * fb.width + x
                buf.position(o)
                buf.get(fb.pixels, o, w)
            }
        }
        shmRects++
    }

    private fun readCursor(hotX: Int, hotY: Int, w: Int, h: Int) {
        if (w > MAX_CURSOR || h > MAX_CURSOR) throw IOException("Zeiger ${w}x$h zu groß")
        val pixels = readBytes(w * h * 4, w * h * 4)
        val maskRow = (w + 7) / 8
        val mask = readBytes(maskRow * h, maskRow * h)
        val argb = IntArray(w * h) { i ->
            val px = i % w
            val py = i / w
            val visible = (mask[py * maskRow + px / 8].toInt() shr (7 - px % 8)) and 1 == 1
            if (!visible) 0 else OPAQUE or ((pixels[i * 4 + 2].toInt() and 0xFF) shl 16) or
                ((pixels[i * 4 + 1].toInt() and 0xFF) shl 8) or (pixels[i * 4].toInt() and 0xFF)
        }
        listener.onCursor(RemoteCursor(w, h, hotX, hotY, argb))
    }

    // ---- ZRLE (RFC 6143 7.7.6) ------------------------------------------------------------

    private val tile = IntArray(64 * 64)
    private val palette = IntArray(128)

    private fun readZrle(x: Int, y: Int, w: Int, h: Int) {
        val length = inp.readInt()
        // Obergrenze: unkomprimierte Kacheln plus zlib-Aufschlag.
        val data = readBytes(length, w * h * 4 + (1 shl 20))
        zrleBuffer.feed(data)
        val z = zrleBuffer
        var ty = y
        while (ty < y + h) {
            val th = minOf(64, y + h - ty)
            var tx = x
            while (tx < x + w) {
                val tw = minOf(64, x + w - tx)
                val n = tw * th
                val sub = z.u8()
                when {
                    sub == 0 -> for (i in 0 until n) tile[i] = z.cpixel()
                    sub == 1 -> tile.fill(z.cpixel(), 0, n)
                    sub in 2..16 -> {
                        for (i in 0 until sub) palette[i] = z.cpixel()
                        val bits = if (sub == 2) 1 else if (sub <= 4) 2 else 4
                        val mask = (1 shl bits) - 1
                        for (row in 0 until th) {
                            var byte = 0
                            var left = 0
                            for (col in 0 until tw) {
                                if (left == 0) { byte = z.u8(); left = 8 }
                                left -= bits
                                tile[row * tw + col] = palette[(byte shr left) and mask]
                            }
                        }
                    }
                    sub == 128 -> {
                        var i = 0
                        while (i < n) {
                            val color = z.cpixel()
                            val run = z.runLength()
                            tile.fill(color, i, minOf(n, i + run)); i += run
                        }
                    }
                    sub >= 130 -> {
                        val size = sub - 128
                        for (p in 0 until size) palette[p] = z.cpixel()
                        var i = 0
                        while (i < n) {
                            val index = z.u8()
                            val run = if (index and 0x80 != 0) z.runLength() else 1
                            tile.fill(palette[index and 0x7F], i, minOf(n, i + run)); i += run
                        }
                    }
                    else -> throw IOException("ungültige ZRLE-Unterkodierung $sub")
                }
                val fb = framebuffer
                synchronized(fb.lock) {
                    for (row in 0 until th) System.arraycopy(tile, row * tw, fb.pixels, (ty + row) * fb.width + tx, tw)
                }
                tx += 64
            }
            ty += 64
        }
    }

    // ---- Zwischenablage --------------------------------------------------------------------

    private fun readServerCutText() {
        inp.skipBytes(3)
        val length = inp.readInt()
        if (length >= 0) {
            val bytes = readBytes(length, MAX_CLIPBOARD)
            listener.onClipboard(String(bytes, Charsets.ISO_8859_1))
            return
        }
        val payload = readBytes(-length, MAX_CLIPBOARD + 4)
        if (payload.size < 4) throw IOException("Zwischenablage-Nachricht zu kurz")
        val flags = ((payload[0].toInt() and 0xFF) shl 24) or ((payload[1].toInt() and 0xFF) shl 16) or
            ((payload[2].toInt() and 0xFF) shl 8) or (payload[3].toInt() and 0xFF)
        when {
            flags and EXT_CAPS != 0 -> {
                extendedClipboard = true
                write {
                    // Eigene Fähigkeiten: nur Text, max. 10 MiB
                    val caps = ByteArrayOutputStream().apply { DataOutputStream(this).writeInt(MAX_CLIPBOARD) }.toByteArray()
                    writeExtendedClipboard(it, EXT_CAPS or EXT_TEXT or EXT_REQUEST or EXT_PEEK or EXT_NOTIFY or EXT_PROVIDE, caps)
                }
            }
            flags and EXT_NOTIFY != 0 -> if (flags and EXT_TEXT != 0) write { writeExtendedClipboard(it, EXT_REQUEST or EXT_TEXT, ByteArray(0)) }
            flags and EXT_REQUEST != 0 -> {
                val text = localClipboard ?: return
                val utf8 = (text.replace("\r\n", "\n").replace("\n", "\r\n") + "\u0000").toByteArray(Charsets.UTF_8)
                val body = ByteArrayOutputStream()
                DataOutputStream(body).apply { writeInt(utf8.size); write(utf8) }
                write { writeExtendedClipboard(it, EXT_PROVIDE or EXT_TEXT, deflate(body.toByteArray())) }
            }
            flags and EXT_PEEK != 0 -> write {
                writeExtendedClipboard(it, EXT_NOTIFY or if (localClipboard != null) EXT_TEXT else 0, ByteArray(0))
            }
            flags and EXT_PROVIDE != 0 && flags and EXT_TEXT != 0 -> {
                val data = inflate(payload.copyOfRange(4, payload.size))
                if (data.size >= 4) {
                    val size = DataInputStream(data.inputStream()).readInt()
                    val text = String(data, 4, minOf(size, data.size - 4), Charsets.UTF_8).trimEnd('\u0000').replace("\r\n", "\n")
                    listener.onClipboard(text)
                }
            }
        }
    }

    private fun writeExtendedClipboard(o: DataOutputStream, flags: Int, body: ByteArray) {
        o.writeByte(6); o.write(ByteArray(3)); o.writeInt(-(4 + body.size)); o.writeInt(flags); o.write(body)
    }

    // ---- Hilfen -----------------------------------------------------------------------------

    private fun requestUpdate(incremental: Boolean) {
        val fb = framebuffer
        write {
            it.writeByte(3); it.writeByte(if (incremental) 1 else 0)
            it.writeShort(0); it.writeShort(0); it.writeShort(fb.width); it.writeShort(fb.height)
        }
    }

    private fun readString(): String {
        val length = inp.readInt()
        if (length !in 0..(1 shl 20)) throw IOException("ungültige Zeichenkettenlänge $length")
        return String(readBytes(length, MAX_STRING), Charsets.UTF_8)
    }

    /** Liest genau [length] Byte; Längen vom Server werden vor der Allokation begrenzt. */
    private fun readBytes(length: Int, max: Int): ByteArray {
        if (length !in 0..max) throw IOException("Länge $length außerhalb 0..$max")
        return ByteArray(length).also { inp.readFully(it) }
    }

    private inline fun write(block: (DataOutputStream) -> Unit) {
        if (closed) return
        try {
            synchronized(writeLock) {
                block(out)
                out.flush()
            }
        } catch (e: IOException) {
            if (!closed) throw e
        }
    }

    /** Liefert dekomprimierte Bytes des fortlaufenden ZRLE-zlib-Stroms. */
    private class ZlibBuffer(private val inflater: Inflater) {
        private val buf = ByteArray(1 shl 16)
        private var pos = 0
        private var len = 0

        fun feed(data: ByteArray) {
            inflater.setInput(data)
        }

        fun u8(): Int {
            if (pos == len) refill()
            return buf[pos++].toInt() and 0xFF
        }

        /** CPIXEL: 3 Bytes (B, G, R) bei 32 bpp/Tiefe 24, Little Endian. */
        fun cpixel(): Int = OPAQUE or u8() or (u8() shl 8) or (u8() shl 16)

        fun runLength(): Int {
            var run = 1
            while (true) {
                val b = u8()
                run += b
                if (b != 255) return run
            }
        }

        private fun refill() {
            val n = inflater.inflate(buf)
            if (n == 0) {
                if (inflater.needsInput()) throw EOFException("ZRLE: Daten zu kurz")
                throw IOException("ZRLE: zlib-Fehler")
            }
            pos = 0
            len = n
        }
    }

    companion object {
        const val ENC_RAW = 0
        const val ENC_COPYRECT = 1
        const val ENC_ZRLE = 16
        const val ENC_CURSOR = -239
        const val ENC_DESKTOP_SIZE = -223
        const val ENC_LAST_RECT = -224
        const val ENC_EXTENDED_DESKTOP_SIZE = -308
        const val ENC_EXTENDED_CLIPBOARD = 0xC0A1E5CE.toInt()
        /** Private Kodierung von aether-plasma-bridge: Pixel liegen in `fb.shm` (ADR-045). */
        const val ENC_AETHER_SHM = 0x41455301

        /**
         * Über einen lokalen Unix-Socket ist Bandbreite kein Engpass: Raw kostet am
         * wenigsten CPU. ZRLE als Ausweichkodierung, CopyRect für Verschiebungen.
         */
        val DEFAULT_ENCODINGS = listOf(
            ENC_COPYRECT, ENC_RAW, ENC_ZRLE,
            ENC_EXTENDED_DESKTOP_SIZE, ENC_DESKTOP_SIZE, ENC_LAST_RECT, ENC_CURSOR, ENC_EXTENDED_CLIPBOARD,
        )

        /** Angekündigte und durchgesetzte Grenze der Zwischenablage (10 MiB). */
        const val MAX_CLIPBOARD = 10 shl 20
        private const val MAX_STRING = 64 shl 10
        private const val MAX_CURSOR = 256

        const val MIN_SIZE = 320
        const val MAX_SIZE = 8192

        private const val SECURITY_NONE = 1
        private const val SECURITY_VNC = 2
        private const val OPAQUE = 0xFF shl 24

        private const val EXT_TEXT = 1
        private const val EXT_CAPS = 1 shl 24
        private const val EXT_REQUEST = 1 shl 25
        private const val EXT_PEEK = 1 shl 26
        private const val EXT_NOTIFY = 1 shl 27
        private const val EXT_PROVIDE = 1 shl 28

        private fun deflate(data: ByteArray): ByteArray {
            val d = Deflater()
            d.setInput(data); d.finish()
            val out = ByteArrayOutputStream()
            val b = ByteArray(8192)
            while (!d.finished()) out.write(b, 0, d.deflate(b))
            d.end()
            return out.toByteArray()
        }

        private fun inflate(data: ByteArray): ByteArray {
            val i = Inflater()
            i.setInput(data)
            val out = ByteArrayOutputStream()
            val b = ByteArray(8192)
            while (!i.finished()) {
                val n = i.inflate(b)
                if (n == 0 && (i.needsInput() || i.needsDictionary())) break
                out.write(b, 0, n)
                if (out.size() > MAX_CLIPBOARD + 4) {
                    i.end()
                    throw IOException("Zwischenablage größer als ${MAX_CLIPBOARD shr 20} MiB")
                }
            }
            i.end()
            return out.toByteArray()
        }
    }
}
