package org.aetherlinux.ui.desktop

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.util.Log
import java.io.File
import java.io.IOException
import org.aetherlinux.engine.desktop.vnc.RfbClient

/**
 * Verbindung zum VNC-Server der Desktop-Sitzung über dessen Unix-Socket
 * (`vnc.sock`, Modus 0600, nur für die App erreichbar – ADR-030). Läuft auf
 * einem eigenen Thread; [close] trennt, ohne die Sitzung zu beenden.
 */
class VncConnection(
    private val socket: File,
    private val password: String,
    private val listener: RfbClient.Listener,
    /** Gemeinsamer Bildpuffer der Plasma-Brücke; Xvnc ignoriert die Kodierung. */
    private val shmFile: java.io.File?,
    private val onState: (Status) -> Unit,
) {
    sealed interface Status {
        data object Connecting : Status
        data class Connected(val client: RfbClient) : Status
        data class Disconnected(val error: String?) : Status
    }

    @Volatile private var local: LocalSocket? = null
    @Volatile private var client: RfbClient? = null
    @Volatile private var closed = false

    private val thread = Thread({ runConnection() }, "aether-vnc").apply { isDaemon = true }

    fun start() = thread.start()

    private fun runConnection() {
        onState(Status.Connecting)
        var error: String? = null
        try {
            val s = LocalSocket(LocalSocket.SOCKET_STREAM)
            local = s
            s.connect(LocalSocketAddress(socket.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
            val c = RfbClient(s.inputStream, s.outputStream, password, listener, shmFile = shmFile)
            client = c
            if (closed) return
            c.handshake()
            onState(Status.Connected(c))
            c.run()
        } catch (e: IOException) {
            if (!closed) {
                error = e.message ?: e.javaClass.simpleName
                Log.w(TAG, "VNC-Verbindung beendet", e)
            }
        } catch (e: RuntimeException) {
            // Programmfehler im Protokoll-Code darf nicht die ganze App beenden (eigener Thread).
            error = e.message ?: e.javaClass.simpleName
            Log.e(TAG, "VNC-Protokollfehler", e)
        } finally {
            closeQuietly()
            onState(Status.Disconnected(error))
        }
    }

    fun close() {
        closed = true
        closeQuietly()
    }

    private fun closeQuietly() {
        client?.close()
        try {
            local?.shutdownInput()
        } catch (_: IOException) {
        }
        try {
            local?.close()
        } catch (_: IOException) {
        }
    }

    private companion object {
        const val TAG = "AetherVnc"
    }
}
