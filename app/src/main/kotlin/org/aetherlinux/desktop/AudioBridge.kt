package org.aetherlinux.desktop

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.File

/**
 * Lokale Audio-Brücke (optional, ADR-030): PipeWire im Gast schreibt über
 * `module-pipe-sink` rohes PCM (s16le, 48 kHz, Stereo) in die FIFO
 * `audio.fifo` des privaten Display-Verzeichnisses; die App liest sie und
 * spielt sie mit AudioTrack ab. Kein Netzwerk-Port, kein Fremdzugriff.
 */
class AudioBridge(private val fifo: File) {
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "aether-audio").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.join(1_000)
        thread = null
    }

    private fun loop() {
        val minBuffer = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build(),
            )
            .setBufferSizeInBytes(maxOf(minBuffer, RATE * 4 / 10)) // ≈ 100 ms
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        val buffer = ByteArray(8192)
        var rest = 0
        try {
            track.play()
            while (running) {
                if (!fifo.exists()) {
                    Thread.sleep(500)
                    continue
                }
                // O_NONBLOCK: Öffnen und Lesen blockieren nicht, poll() mit Timeout
                // erlaubt ein sauberes Beenden.
                val fd = try {
                    Os.open(fifo.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0)
                } catch (e: ErrnoException) {
                    Thread.sleep(500)
                    continue
                }
                try {
                    val poll = StructPollfd().apply { this.fd = fd; events = OsConstants.POLLIN.toShort() }
                    while (running) {
                        if (Os.poll(arrayOf(poll), 200) <= 0) continue
                        val n = try {
                            Os.read(fd, buffer, rest, buffer.size - rest)
                        } catch (e: ErrnoException) {
                            if (e.errno == OsConstants.EAGAIN) 0 else throw e
                        }
                        if (n > 0) {
                            // Nur ganze Frames (4 Byte) schreiben, den Rest aufheben.
                            val total = rest + n
                            val whole = total - total % 4
                            track.write(buffer, 0, whole)
                            rest = total - whole
                            System.arraycopy(buffer, whole, buffer, 0, rest)
                        } else if (n == 0 && poll.revents.toInt() and OsConstants.POLLHUP != 0) {
                            Thread.sleep(100)
                        }
                    }
                } finally {
                    Os.close(fd)
                }
            }
        } catch (e: ErrnoException) {
            Log.w(TAG, "Audio-Brücke beendet", e)
        } catch (_: InterruptedException) {
        } finally {
            track.stop()
            track.release()
        }
    }

    private companion object {
        const val TAG = "AetherAudio"
        const val RATE = 48_000
    }
}
