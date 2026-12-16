package org.aetherlinux.runtime.api

import kotlinx.coroutines.flow.Flow

/** Ergebnis eines abgeschlossenen Prozesses. */
data class ProcessResult(
    val exitCode: Int?,
    val stdout: List<String>,
    val stderr: List<String>,
    val durationMillis: Long,
    val timedOut: Boolean,
    /** Gesetzt, wenn der Prozess gar nicht gestartet werden konnte (z. B. EACCES). */
    val launchError: String? = null,
) {
    val succeeded: Boolean get() = launchError == null && !timedOut && exitCode == 0
}

/** Ereignisse eines laufenden Prozesses für Streaming-Anzeigen. */
sealed interface ProcessEvent {
    data object Started : ProcessEvent
    data class Stdout(val line: String) : ProcessEvent
    data class Stderr(val line: String) : ProcessEvent
    data class Finished(val result: ProcessResult) : ProcessEvent
}

/** Startet Host-Prozesse. Implementierung: `runtime:process`. */
interface ProcessRunner {
    /** Führt den Prozess aus und wartet auf das Ende (Abbruch beendet den Prozess). */
    suspend fun run(spec: LaunchSpec): ProcessResult

    /** Wie [run], liefert aber Ausgaben zeilenweise, sobald sie entstehen. */
    fun stream(spec: LaunchSpec): Flow<ProcessEvent>
}
