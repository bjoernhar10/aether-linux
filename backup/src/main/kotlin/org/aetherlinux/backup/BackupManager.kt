package org.aetherlinux.backup

import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.aetherlinux.instance.InstanceConfig

/** Metadaten der gesicherten Instanz. */
@Serializable
data class BackupInstanceInfo(
    val id: String,
    val name: String,
    val sourceId: String,
    val createdAtMillis: Long,
    val defaultUser: String? = null,
    val config: InstanceConfig = InstanceConfig(),
    /** Erkannte Distribution (`Distribution.id`), falls bekannt. */
    val distribution: String? = null,
    val architecture: String? = null,
)

/**
 * Kopfdatei einer Sicherung (ADR-035), erster Eintrag im Archiv
 * (`aether-backup/manifest.json`). Enthält die erwartete Anzahl der
 * RootFS-Einträge und Inhaltsbytes, damit Fortschritt und Speicherbedarf
 * vor dem Wiederherstellen bekannt sind.
 */
@Serializable
data class BackupManifest(
    val format: String = FORMAT,
    val formatVersion: Int = FORMAT_VERSION,
    val createdAtMillis: Long,
    /** Erzeugende App-Version (nur Information). */
    val creator: String,
    val instance: BackupInstanceInfo,
    val entries: Long,
    val contentBytes: Long,
    /** Nicht sicherbare Einträge (Sockets, FIFOs, Gerätedateien), die übersprungen wurden. */
    val skippedSpecial: Long = 0,
) {
    companion object {
        const val FORMAT = "aether-backup"
        const val FORMAT_VERSION = 1
    }
}

/** Letzter Eintrag im Archiv (`aether-backup/integrity.json`). */
@Serializable
data class BackupIntegrity(
    val algorithm: String = ALGORITHM,
    /** SHA-256 (hex) über Manifest und die kanonische Darstellung aller RootFS-Einträge. */
    val digest: String,
    val entries: Long,
    val contentBytes: Long,
) {
    companion object {
        const val ALGORITHM = "SHA-256"
    }
}

/** Fortschritt einer Sicherungs-/Wiederherstellungsoperation. */
data class BackupProgress(
    val phase: Phase,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val entriesDone: Long = 0,
    val entriesTotal: Long = 0,
) {
    enum class Phase { PREPARING, STOPPING, SCANNING, WRITING, READING, VERIFYING, SWAPPING }

    /** 0..1 oder `null` (unbestimmt). Leere Einträge zählen pauschal, damit viele kleine Dateien vorankommen. */
    val fraction: Float?
        get() {
            val total = bytesTotal + entriesTotal * ENTRY_WEIGHT
            if (total <= 0) return null
            return ((bytesDone + entriesDone * ENTRY_WEIGHT).toDouble() / total).coerceIn(0.0, 1.0).toFloat()
        }

    private companion object {
        const val ENTRY_WEIGHT = 4096L
    }
}

/** Fehler beim Sichern oder Wiederherstellen (Meldung für den Nutzer). */
open class BackupException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Archiv beschädigt, unvollständig oder manipuliert. */
class IntegrityException(message: String) : BackupException(message)

/** Kein Aether-Backup oder neuere, unbekannte Formatversion. */
class UnsupportedBackupException(message: String) : BackupException(message)

class InsufficientSpaceException(val requiredBytes: Long, val availableBytes: Long) :
    BackupException("Zu wenig freier Speicher: ${availableBytes / MIB} MiB frei, ${requiredBytes / MIB} MiB benötigt") {
    private companion object {
        const val MIB = 1024L * 1024
    }
}

object BackupNaming {
    const val EXTENSION = ".aether-backup.tar.gz"
    const val MIME_TYPE = "application/gzip"
    private val formatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

    /** Dateiname für eine Sicherung, sortierbar nach Zeit (UTC). */
    fun fileName(instanceId: String, createdAtMillis: Long): String =
        "$instanceId-${formatter.format(Instant.ofEpochMilli(createdAtMillis))}$EXTENSION"

    fun isBackupFile(name: String): Boolean = name.endsWith(EXTENSION)
}

internal object BackupFormat {
    const val MANIFEST = "aether-backup/manifest.json"
    const val INTEGRITY = "aether-backup/integrity.json"
    const val ROOTFS = "rootfs/"
    const val MAX_METADATA_BYTES = 1024 * 1024
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
}
