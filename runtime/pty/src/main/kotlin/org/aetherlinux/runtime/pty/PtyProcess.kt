package org.aetherlinux.runtime.pty

import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.aetherlinux.runtime.api.LaunchSpec

/** JNI-Schnittstelle zu `libaetherpty.so`. */
internal object PtyNative {
    init {
        System.loadLibrary("aetherpty")
    }

    @JvmStatic external fun createSubprocess(
        path: String, argv: Array<String>, envp: Array<String>, cwd: String?, rows: Int, cols: Int,
    ): IntArray

    @JvmStatic external fun setWindowSize(fd: Int, rows: Int, cols: Int)
    @JvmStatic external fun waitFor(pid: Int): Int
    @JvmStatic external fun sendSignal(pid: Int, signal: Int, group: Boolean): Int
    @JvmStatic external fun close(fd: Int)
}

/**
 * Ein Prozess mit Pseudo-Terminal. Der Prozess ist Sitzungs- und
 * Gruppenleiter; [signal] mit `group = true` erreicht alle Prozesse der Sitzung.
 */
class PtyProcess private constructor(val pid: Int, private val masterFd: Int) {
    private val pfd: ParcelFileDescriptor = ParcelFileDescriptor.adoptFd(masterFd)

    /** Ausgabe des Terminals. Endet mit EOF/EIO, wenn alle Schreiber das PTY geschlossen haben. */
    val output: InputStream = FileInputStream(pfd.fileDescriptor)
    val input: OutputStream = FileOutputStream(pfd.fileDescriptor)

    fun resize(rows: Int, columns: Int) = PtyNative.setWindowSize(masterFd, rows, columns)

    /** Blockiert bis zum Prozessende: Exitcode oder 128+Signal. */
    fun waitFor(): Int = PtyNative.waitFor(pid)

    fun signal(signal: Int, group: Boolean = true): Boolean = PtyNative.sendSignal(pid, signal, group) == 0

    fun closeTerminal() {
        try {
            pfd.close()
        } catch (_: java.io.IOException) {
            // bereits geschlossen
        }
    }

    companion object {
        const val SIGHUP = 1
        const val SIGINT = 2
        const val SIGKILL = 9
        const val SIGTERM = 15

        @Throws(IOException::class)
        fun start(spec: LaunchSpec, rows: Int, columns: Int): PtyProcess {
            val env = (if (spec.inheritEnvironment) System.getenv() else emptyMap()) + spec.environment
            val result = PtyNative.createSubprocess(
                spec.executable.path,
                (listOf(spec.executable.path) + spec.arguments).toTypedArray(),
                env.map { (k, v) -> "$k=$v" }.toTypedArray(),
                spec.workingDirectory?.path,
                rows,
                columns,
            )
            return PtyProcess(result[0], result[1])
        }
    }
}
