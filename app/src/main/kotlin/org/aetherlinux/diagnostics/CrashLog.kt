package org.aetherlinux.diagnostics

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Lokales Fehlerprotokoll für den Diagnosebericht: Abstürze (ungefangene Ausnahmen) und
 * Fehler aus Hintergrundaufgaben. Ohne ADB gibt es sonst keinen Weg, nach einem Absturz
 * an den Stacktrace zu kommen. Die Dateien bleiben im App-Speicher und verlassen das Gerät
 * nur, wenn der Nutzer den Bericht selbst exportiert (ADR-007).
 */
class CrashLog(
    private val directory: File,
    private val maxReports: Int = 5,
    private val maxErrorBytes: Int = 64 * 1024,
) {
    private val errorFile get() = File(directory, "errors.log")

    /** Schreibt einen Absturzbericht; ältere Berichte über [maxReports] werden gelöscht. */
    @Synchronized
    fun recordCrash(threadName: String, error: Throwable, nowMillis: Long = System.currentTimeMillis()) {
        directory.mkdirs()
        File(directory, "crash-$nowMillis.txt").writeText(
            "Zeit: ${timestamp(nowMillis)}\nThread: $threadName\n\n${stackTrace(error)}",
        )
        reports().drop(maxReports).forEach { it.delete() }
    }

    /** Hängt einen Fehler an `errors.log` an; die Datei wird auf [maxErrorBytes] gekürzt (älteste zuerst). */
    @Synchronized
    fun recordError(context: String, error: Throwable, nowMillis: Long = System.currentTimeMillis()) {
        directory.mkdirs()
        errorFile.appendText("--- ${timestamp(nowMillis)} $context\n${stackTrace(error)}\n")
        val bytes = errorFile.readBytes()
        if (bytes.size > maxErrorBytes) {
            val tail = String(bytes, bytes.size - maxErrorBytes, maxErrorBytes, Charsets.UTF_8)
            // Beim nächsten vollständigen Eintrag beginnen, nicht mitten in einer Zeile.
            val start = tail.indexOf("\n--- ").takeIf { it >= 0 }?.plus(1) ?: 0
            errorFile.writeText(tail.substring(start))
        }
    }

    /** Absturzberichte, neueste zuerst. */
    fun reports(): List<File> =
        directory.listFiles { f -> f.isFile && f.name.startsWith("crash-") && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.name.removePrefix("crash-").removeSuffix(".txt").toLongOrNull() ?: 0 }
            .orEmpty()

    fun errors(): String = errorFile.takeIf { it.isFile }?.readText().orEmpty()

    /** Löscht alle Berichte (nach Bestätigung durch den Nutzer). */
    @Synchronized
    fun clear() {
        reports().forEach { it.delete() }
        errorFile.delete()
    }

    /** Hängt sich vor den bisherigen Handler; der Absturz selbst läuft danach unverändert weiter. */
    fun installAsDefaultHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { recordCrash(thread.name, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun stackTrace(error: Throwable): String =
        StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()

    companion object {
        fun timestamp(millis: Long): String =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.ROOT)
                .apply { timeZone = TimeZone.getTimeZone("UTC") }
                .format(Date(millis))
    }
}
