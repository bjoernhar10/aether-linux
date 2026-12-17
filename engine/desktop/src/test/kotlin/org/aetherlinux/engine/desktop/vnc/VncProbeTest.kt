package org.aetherlinux.engine.desktop.vnc

import java.awt.image.BufferedImage
import java.io.File
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.concurrent.thread
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Diagnose: verbindet sich mit einem laufenden VNC-Server und speichert ein
 * Bildschirmfoto. Nur mit `-Paether.vnc.probe=host:port:passwort:ausgabe.png`.
 */
class VncProbeTest {
    @Test
    fun probe() {
        val spec = System.getProperty("aether.vnc.probe")
        assumeTrue("aether.vnc.probe nicht gesetzt", spec != null)
        val (host, port, password, out) = spec!!.split(":", limit = 4)
        val socket: java.io.Closeable
        val input: java.io.InputStream
        val output: java.io.OutputStream
        if (host == "unix") {
            val ch = java.nio.channels.SocketChannel.open(java.net.UnixDomainSocketAddress.of(port))
            socket = ch; input = java.nio.channels.Channels.newInputStream(ch); output = java.nio.channels.Channels.newOutputStream(ch)
        } else {
            val s = Socket(host, port.toInt())
            socket = s; input = s.getInputStream(); output = s.getOutputStream()
        }
        socket.use {
            val frames = CountDownLatch(3)
            val encodings = System.getProperty("aether.vnc.encodings")?.split(",")?.map { it.trim().toInt() }
                ?: RfbClient.DEFAULT_ENCODINGS
            val delayMs = System.getProperty("aether.vnc.delay")?.toLong() ?: 0L
            val delayed = DelayedOutput(output, passThrough = 30, delayMs = delayMs)
            val client = RfbClient(input, delayed, password.ifEmpty { null }, object : RfbClient.Listener {
                override fun onFrame(dirty: RfbClient.Rect) { frames.countDown() }
            }, encodings)
            client.handshake()
            println("Server: ${client.framebuffer.width}x${client.framebuffer.height}")
            thread(isDaemon = true) { try { client.run() } catch (_: Exception) { } }
            frames.await(120, TimeUnit.SECONDS)
            Thread.sleep(3000)
            val fb = client.framebuffer
            synchronized(fb.lock) {
                val img = BufferedImage(fb.width, fb.height, BufferedImage.TYPE_INT_RGB)
                img.setRGB(0, 0, fb.width, fb.height, fb.pixels, 0, fb.width)
                check(ImageIO.write(img, "png", File(out)))
            }
            println("Farben: ${fb.distinctColors()}")
            client.close()
        }
    }

    /** Lässt den Handshake durch und hält alles Weitere [delayMs] zurück (Diagnose). */
    private class DelayedOutput(private val target: java.io.OutputStream, private var passThrough: Int, delayMs: Long) : java.io.OutputStream() {
        private val release = System.currentTimeMillis() + delayMs
        override fun write(b: Int) { gate(1); target.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { gate(len); target.write(b, off, len) }
        override fun flush() = target.flush()
        private fun gate(n: Int) {
            if (passThrough > 0) { passThrough -= n; return }
            val wait = release - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
        }
    }
}
