package org.aetherlinux.desktop

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.File
import java.io.FileDescriptor

/**
 * Lokale Audio-Brücke (ADR-047): PulseAudio im Gast schreibt über `module-pipe-sink` rohes PCM
 * (s16le, 48 kHz, Stereo, feste Latenz 21 ms) in die FIFO `audio.fifo` des privaten
 * Display-Verzeichnisses; die App spielt es mit AudioTrack ab. Kein Netzwerk-Port.
 *
 * Latenz: AudioTrack im Low-Latency-Modus mit kleinem Puffer, der nur nach Aussetzern wächst.
 * Geschrieben wird nicht blockierend; was nicht mehr in den Puffer passt, wird verworfen – so
 * bleibt die Verzögerung auch bei Taktabweichung zwischen Gast und Android begrenzt.
 * Lautstärke, Kopfhörer und Bluetooth übernimmt Android (Medien-Lautstärke, aktuelles Ausgabegerät).
 */
class AudioBridge(private val fifo: File) {
    @Volatile private var running = false
    /** Stumm: weiterlesen (die FIFO darf nicht volllaufen), aber nichts abspielen. */
    @Volatile var muted = false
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
            .setBufferSizeInBytes(maxOf(minBuffer, RATE * FRAME * MAX_BUFFER_MS / 1000))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        val tuner = BufferTuner(track.bufferCapacityInFrames, minBuffer / FRAME)
        track.setBufferSizeInFrames(tuner.frames)
        val buffer = ByteArray(RATE * FRAME / 50) // 20 ms
        var rest = 0
        var idleSince = 0L
        try {
            while (running) {
                if (!fifo.exists()) {
                    Thread.sleep(500)
                    continue
                }
                // O_NONBLOCK: Öffnen und Lesen blockieren nicht, poll() mit Timeout erlaubt sauberes Beenden.
                val fd = try {
                    Os.open(fifo.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0)
                } catch (e: ErrnoException) {
                    Thread.sleep(500)
                    continue
                }
                try {
                    drain(fd, buffer) // Altes Material (bis 340 ms) aus der Zeit ohne Leser verwerfen.
                    val poll = StructPollfd().apply { this.fd = fd; events = OsConstants.POLLIN.toShort() }
                    while (running) {
                        if (Os.poll(arrayOf(poll), 100) <= 0) {
                            // Gast-Sink ruht (module-suspend-on-idle): Ausgabe anhalten, spart Akku.
                            if (track.playState == AudioTrack.PLAYSTATE_PLAYING && System.nanoTime() - idleSince > IDLE_NANOS) {
                                track.pause()
                                track.flush()
                            }
                            continue
                        }
                        val n = read(fd, buffer, rest)
                        if (n > 0) {
                            idleSince = System.nanoTime()
                            val total = rest + n
                            val whole = total - total % FRAME // nur ganze Frames
                            if (!muted) {
                                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                                track.write(buffer, 0, whole, AudioTrack.WRITE_NON_BLOCKING)
                                tuner.underruns(track.underrunCount)?.let { track.setBufferSizeInFrames(it) }
                            }
                            rest = total - whole
                            System.arraycopy(buffer, whole, buffer, 0, rest)
                        } else if (poll.revents.toInt() and OsConstants.POLLHUP != 0) {
                            Thread.sleep(50) // Schreiber (PulseAudio) weg; FIFO bleibt offen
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

    private fun drain(fd: FileDescriptor, buffer: ByteArray) {
        while (read(fd, buffer, 0) > 0) Unit
    }

    private fun read(fd: FileDescriptor, buffer: ByteArray, offset: Int): Int = try {
        Os.read(fd, buffer, offset, buffer.size - offset)
    } catch (e: ErrnoException) {
        if (e.errno == OsConstants.EAGAIN) 0 else throw e
    }

    /** Puffergröße: klein beginnen, nach jedem neuen Aussetzer um 10 ms wachsen (bis zur Kapazität). */
    class BufferTuner(private val capacity: Int, minimum: Int) {
        var frames: Int = minOf(capacity, maxOf(minimum, RATE * START_BUFFER_MS / 1000))
            private set
        private var seen = 0

        /** Neue Größe, wenn seit dem letzten Aufruf Aussetzer dazukamen, sonst null. */
        fun underruns(count: Int): Int? {
            if (count <= seen) return null
            seen = count
            val next = minOf(capacity, frames + RATE / 100)
            if (next == frames) return null
            frames = next
            return next
        }
    }

    companion object {
        private const val TAG = "AetherAudio"
        const val RATE = 48_000
        private const val FRAME = 4
        private const val START_BUFFER_MS = 20
        private const val MAX_BUFFER_MS = 200
        private const val IDLE_NANOS = 1_000_000_000L
    }
}

/**
 * Optionales Mikrofon (ADR-047): AudioRecord (48 kHz, Mono, s16le) → FIFO `mic.fifo`, die
 * PulseAudio im Gast als Quelle `aether_mic` liest (`module-pipe-source`). Nur nach ausdrücklicher
 * Android-Berechtigung (RECORD_AUDIO) und eigener Einstellung; Android zeigt dabei das
 * Mikrofon-Symbol und liefert im Hintergrund Stille.
 */
class MicBridge(private val fifo: File) {
    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission") // Aufrufer prüft RECORD_AUDIO vor dem Start.
    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "aether-mic").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        thread?.join(1_000)
        thread = null
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        val min = AudioRecord.getMinBufferSize(AudioBridge.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, AudioBridge.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 9_600))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Mikrofon nicht verfügbar", e)
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return
        }
        val chunk = ByteArray(AudioBridge.RATE * 2 / 100) // 10 ms
        var fd: FileDescriptor? = null
        try {
            record.startRecording()
            while (running) {
                val n = record.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                if (fd == null) {
                    // PulseAudio hält die FIFO offen; ohne Leser (ENXIO) oder ohne FIFO wird verworfen.
                    fd = try {
                        if (fifo.exists()) Os.open(fifo.path, OsConstants.O_WRONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0) else null
                    } catch (_: ErrnoException) {
                        null
                    }
                    if (fd == null) continue
                }
                try {
                    Os.write(fd, chunk, 0, n)
                } catch (e: ErrnoException) {
                    if (e.errno != OsConstants.EAGAIN) { // EAGAIN: Gast liest gerade nicht – verwerfen
                        Os.close(fd)
                        fd = null
                    }
                }
            }
        } finally {
            fd?.let { runCatching { Os.close(it) } }
            runCatching { record.stop() }
            record.release()
        }
    }

    private companion object {
        const val TAG = "AetherMic"
    }
}
