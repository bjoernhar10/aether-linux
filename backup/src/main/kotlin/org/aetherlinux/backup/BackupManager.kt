package org.aetherlinux.backup

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.Flow

/** Beschreibung einer Sicherung (wird als Kopfdatei im Archiv abgelegt). */
data class BackupManifest(
    val formatVersion: Int,
    val instanceId: String,
    val createdAtMillis: Long,
    val sourceId: String,
)

sealed interface BackupProgress {
    data class Running(val bytesDone: Long) : BackupProgress
    data class Completed(val manifest: BackupManifest) : BackupProgress
    data class Failed(val reason: String) : BackupProgress
}

object BackupNaming {
    const val EXTENSION = ".aether-backup.tar.zst"
    private val formatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

    /** Dateiname für eine Sicherung, sortierbar nach Zeit (UTC). */
    fun fileName(instanceId: String, createdAtMillis: Long): String =
        "$instanceId-${formatter.format(Instant.ofEpochMilli(createdAtMillis))}$EXTENSION"

    fun isBackupFile(name: String): Boolean = name.endsWith(EXTENSION)
}

/**
 * Sichern und Wiederherstellen ganzer Instanzen (RootFS + Metadaten),
 * Ziel per Storage Access Framework. Implementierung: Phase 4.
 */
interface BackupManager {
    fun backup(instanceId: String, destinationUri: String): Flow<BackupProgress>
    fun restore(sourceUri: String): Flow<BackupProgress>
}
