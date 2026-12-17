package org.aetherlinux.runtime.linux.setup

import kotlinx.serialization.Serializable

/**
 * Installationsstufen (Assistentenschritte 9–15). Die Gewichte bestimmen den
 * Gesamtfortschritt und entsprechen grob der Dauer auf einem Tablet.
 */
enum class SetupStage(val title: String, val weight: Int) {
    DOWNLOAD("RootFS herunterladen", 30),
    VERIFY("Download überprüfen", 4),
    EXTRACT("RootFS entpacken", 14),
    PACMAN_INIT("pacman initialisieren", 20),
    PACKAGES("Pakete installieren", 26),
    VERIFY_ENVIRONMENT("Linux-Umgebung überprüfen", 5),
    FINISH("Installation abschließen", 1),
    ;

    companion object {
        private val TOTAL = entries.sumOf { it.weight }

        /** Gesamtfortschritt 0..1 aus abgeschlossenen Stufen und dem Anteil der laufenden. */
        fun overall(completed: Set<SetupStage>, current: SetupStage?, fraction: Float?): Float {
            val done = completed.sumOf { it.weight }.toFloat()
            val running = if (current != null && current !in completed) current.weight * (fraction ?: 0f).coerceIn(0f, 1f) else 0f
            return ((done + running) / TOTAL).coerceIn(0f, 1f)
        }
    }
}

enum class SetupStatus {
    /** Läuft gerade (auf der Platte: nur während eines aktiven Laufs). */
    RUNNING,
    FAILED,
    CANCELLED,
    /** App wurde während eines Laufs beendet (beim nächsten Start erkannt). */
    INTERRUPTED,
    COMPLETED,
}

@Serializable
data class VerificationOutcome(val id: String, val title: String, val passed: Boolean, val output: String)

/**
 * Persistenter Installationsstand einer Instanz (`setup.json`). Eine
 * Installation gilt nur als erfolgreich, wenn [isComplete] – also nach der
 * letzten Stufe, deren Marker nach bestandener Überprüfung geschrieben wird.
 */
@Serializable
data class SetupRecord(
    val version: Int = 1,
    val instanceId: String,
    val profile: InstallProfile,
    val userName: String? = null,
    val status: SetupStatus = SetupStatus.RUNNING,
    val currentStage: SetupStage? = null,
    val completedStages: Set<SetupStage> = emptySet(),
    /** Abgeschlossene Teilschritte im Gast (z. B. `keyring-init`), werden beim Fortsetzen übersprungen. */
    val completedSteps: Set<String> = emptySet(),
    val failedStage: SetupStage? = null,
    val failedStep: String? = null,
    val error: String? = null,
    val attempts: Int = 0,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val finishedAt: Long? = null,
    /** Im Gast gemessener Bedarf der Profilpakete (nach pacman-Initialisierung). */
    val measuredDownloadBytes: Long? = null,
    val measuredInstalledBytes: Long? = null,
    val verification: List<VerificationOutcome> = emptyList(),
) {
    val isComplete: Boolean
        get() = status == SetupStatus.COMPLETED && SetupStage.FINISH in completedStages

    /** Kann mit „Fortsetzen“/„Wiederholen“ weiterlaufen. */
    val isResumable: Boolean
        get() = status == SetupStatus.FAILED || status == SetupStatus.CANCELLED || status == SetupStatus.INTERRUPTED

    val overallFraction: Float get() = SetupStage.overall(completedStages, currentStage, null)
}
