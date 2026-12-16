package org.aetherlinux.runtime.process

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.aetherlinux.core.DispatcherProvider
import org.aetherlinux.runtime.api.LaunchSpec
import org.aetherlinux.runtime.api.ProcessEvent
import org.aetherlinux.runtime.api.ProcessResult
import org.aetherlinux.runtime.api.ProcessRunner

/**
 * [ProcessRunner] auf Basis von [ProcessBuilder]. Kein JNI nötig: Der
 * Prozessstart von Android-Apps erfolgt ohnehin über fork/execve.
 *
 * Bewusst nur APIs, die ab Android 10 (minSdk 29) vorhanden sind –
 * insbesondere kein `Process.pid()`/`ProcessHandle` (Java 9+).
 *
 * Garantien:
 * - stdout und stderr werden nebenläufig gelesen (keine Pipe-Verklemmung).
 * - Zeitüberschreitung oder Coroutine-Abbruch beenden den Prozess
 *   (`destroy`, nach [killGraceMillis] `destroyForcibly`).
 * - Halten Enkelprozesse die Pipes offen, wartet der Runner höchstens
 *   [drainMillis] auf restliche Ausgabe und gibt die Leser dann auf.
 *   (Unter PRoot sorgt `--kill-on-exit` dafür, dass keine Enkel überleben.)
 * - Jeder Prozess wird beim [ProcessSupervisor] an- und abgemeldet.
 */
class JvmProcessRunner(
    private val dispatchers: DispatcherProvider,
    private val supervisor: ProcessSupervisor = ProcessSupervisor(),
    private val killGraceMillis: Long = 500,
    private val drainMillis: Long = 2_000,
    private val maxCapturedLines: Int = 10_000,
) : ProcessRunner {

    override suspend fun run(spec: LaunchSpec): ProcessResult {
        val stdout = ArrayList<String>()
        val stderr = ArrayList<String>()
        var result: ProcessResult? = null
        execute(spec) { event ->
            when (event) {
                is ProcessEvent.Stdout -> if (stdout.size < maxCapturedLines) stdout += event.line
                is ProcessEvent.Stderr -> if (stderr.size < maxCapturedLines) stderr += event.line
                is ProcessEvent.Finished -> result = event.result
                ProcessEvent.Started -> Unit
            }
        }
        return checkNotNull(result).copy(stdout = stdout, stderr = stderr)
    }

    override fun stream(spec: LaunchSpec): Flow<ProcessEvent> = channelFlow {
        execute(spec) { send(it) }
    }

    private suspend fun execute(spec: LaunchSpec, onEvent: suspend (ProcessEvent) -> Unit) {
        val started = System.nanoTime()
        fun elapsed() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)

        val process = withContext(dispatchers.io) {
            try {
                ProcessBuilder(spec.commandLine).apply {
                    spec.workingDirectory?.let { directory(it) }
                    val env = environment()
                    if (!spec.inheritEnvironment) env.clear()
                    env.putAll(spec.environment)
                }.start()
            } catch (e: IOException) {
                onEvent(
                    ProcessEvent.Finished(
                        ProcessResult(null, emptyList(), emptyList(), elapsed(), false, e.message ?: e.toString()),
                    ),
                )
                null
            }
        } ?: return

        val handle = supervisor.register(spec)
        // Leser laufen in einem eigenen Scope, damit ein von Enkelprozessen
        // offen gehaltener Pipe-Lesevorgang das Ende nicht blockiert.
        val readerScope = CoroutineScope(dispatchers.io + Job())
        try {
            onEvent(ProcessEvent.Started)
            withContext(dispatchers.io) { process.outputStream.close() } // kein stdin
            val lines = Channel<ProcessEvent>(Channel.UNLIMITED)
            val readers = listOf(
                readerScope.pump(process.inputStream) { lines.trySend(ProcessEvent.Stdout(it)) },
                readerScope.pump(process.errorStream) { lines.trySend(ProcessEvent.Stderr(it)) },
            )
            readerScope.launch {
                readers.joinAll()
                lines.close()
            }

            val (exit, timedOut) = coroutineScope {
                val forward = launch { for (event in lines) onEvent(event) }
                val exit = withTimeoutOrNull(spec.timeout) {
                    withContext(dispatchers.io) { runInterruptible { process.waitFor() } }
                }
                if (exit == null) withContext(dispatchers.io) { terminate(process) }
                if (withTimeoutOrNull(drainMillis) { forward.join() } == null) {
                    lines.close()
                    forward.join()
                }
                exit to (exit == null)
            }
            onEvent(
                ProcessEvent.Finished(
                    ProcessResult(
                        exitCode = exit,
                        stdout = emptyList(),
                        stderr = emptyList(),
                        durationMillis = elapsed(),
                        timedOut = timedOut,
                    ),
                ),
            )
        } finally {
            if (process.isAlive) withContext(kotlinx.coroutines.NonCancellable + dispatchers.io) { terminate(process) }
            readerScope.cancel()
            supervisor.unregister(handle)
        }
    }

    private fun CoroutineScope.pump(stream: InputStream, emit: (String) -> Unit) = launch {
        stream.bufferedReader().use { reader ->
            while (true) {
                val line = runInterruptible { reader.readLine() } ?: break
                emit(line)
            }
        }
    }

    private fun terminate(process: Process) {
        process.destroy()
        if (!process.waitFor(killGraceMillis, TimeUnit.MILLISECONDS)) {
            process.destroyForcibly()
            process.waitFor(killGraceMillis, TimeUnit.MILLISECONDS)
        }
    }
}
