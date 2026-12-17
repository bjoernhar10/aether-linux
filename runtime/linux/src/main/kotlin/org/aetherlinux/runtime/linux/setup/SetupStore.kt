package org.aetherlinux.runtime.linux.setup

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.json.Json

/**
 * Speichert den Installationsstand einer Instanz in `<instanceDir>/setup.json`
 * (atomar: temporäre Datei + Umbenennen) und das vollständige Protokoll in
 * `setup.log` (begrenzt auf [maxLogBytes], ältere Zeilen werden verworfen).
 */
class SetupStore(
    private val directory: File,
    private val maxLogBytes: Long = 4L * 1024 * 1024,
) {
    val recordFile: File get() = File(directory, "setup.json")
    val logFile: File get() = File(directory, "setup.log")

    @Synchronized
    fun load(): SetupRecord? {
        val file = recordFile
        if (!file.isFile) return null
        return runCatching { json.decodeFromString(SetupRecord.serializer(), file.readText()) }.getOrNull()
    }

    @Synchronized
    fun save(record: SetupRecord) {
        directory.mkdirs()
        val tmp = File(directory, "setup.json.tmp")
        tmp.writeText(json.encodeToString(SetupRecord.serializer(), record))
        try {
            Files.move(tmp.toPath(), recordFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), recordFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Synchronized
    fun update(change: (SetupRecord) -> SetupRecord): SetupRecord? {
        val current = load() ?: return null
        return change(current).also(::save)
    }

    @Synchronized
    fun appendLog(lines: List<String>) {
        if (lines.isEmpty()) return
        directory.mkdirs()
        val file = logFile
        try {
            file.appendText(lines.joinToString("\n", postfix = "\n"))
            if (file.length() > maxLogBytes) trimLog(file)
        } catch (_: IOException) {
            // Protokoll ist Hilfsinformation; ein voller Speicher darf die Installation nicht zusätzlich stören.
        }
    }

    /** Letzte [max] Zeilen des Protokolls. */
    @Synchronized
    fun tail(max: Int): List<String> {
        val file = logFile
        if (!file.isFile) return emptyList()
        return runCatching { file.readLines().takeLast(max) }.getOrDefault(emptyList())
    }

    @Synchronized
    fun clear() {
        recordFile.delete()
        logFile.delete()
        File(directory, "setup.json.tmp").delete()
    }

    private fun trimLog(file: File) {
        val keep = maxLogBytes / 2
        val bytes = file.readBytes()
        var start = (bytes.size - keep).toInt().coerceAtLeast(0)
        while (start < bytes.size && bytes[start] != '\n'.code.toByte()) start++
        val tmp = File(directory, "setup.log.tmp")
        tmp.writeBytes("[… ältere Zeilen gekürzt …]\n".toByteArray() + bytes.copyOfRange((start + 1).coerceAtMost(bytes.size), bytes.size))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    }
}
