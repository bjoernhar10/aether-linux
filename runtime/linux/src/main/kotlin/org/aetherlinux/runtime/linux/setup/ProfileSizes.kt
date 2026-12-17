package org.aetherlinux.runtime.linux.setup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Paketgrößen je Profil, berechnet mit `tools/profile-sizes/compute.py` aus den
 * Paketdatenbanken von Arch Linux ARM (ADR-039). Dient der Schätzung vor der
 * Installation; nach der pacman-Initialisierung misst der Assistent die
 * tatsächlichen Größen im Gast.
 */
@Serializable
data class ProfileSizes(
    val generated: String,
    val source: String,
    val archiveBytes: Long,
    val rootfsInstalledBytes: Long,
    val kernelPackagesBytes: Long,
    val rootfsPackages: Int,
    val profiles: Map<String, Entry>,
) {
    @Serializable
    data class Entry(
        val packages: List<String>,
        val additionalPackages: Int,
        val downloadBytes: Long,
        val installedBytes: Long,
    )

    fun entry(profile: InstallProfile): Entry = profiles.getValue(profile.id)

    fun estimate(profile: InstallProfile): SizeEstimate {
        val e = entry(profile)
        val extracted = fs(rootfsInstalledBytes)
        val finalInstall = fs(rootfsInstalledBytes - kernelPackagesBytes) + fs(e.installedBytes) + e.downloadBytes
        val peak = archiveBytes + extracted
        return SizeEstimate(
            profile = profile,
            downloadBytes = archiveBytes + e.downloadBytes,
            installedBytes = finalInstall,
            peakBytes = maxOf(peak, finalInstall),
            requiredFreeBytes = maxOf(peak, finalInstall) + RESERVE_BYTES,
            additionalPackages = e.additionalPackages,
            dataDate = generated,
        )
    }

    companion object {
        /** Gemessen an einer echten Instanz: Belegung ≈ 1,15 × „Installed Size“ der Pakete. */
        const val FILESYSTEM_FACTOR = 1.15
        const val RESERVE_BYTES = 512L * 1024 * 1024
        private const val RESOURCE = "/org/aetherlinux/runtime/linux/setup/profile-sizes.json"

        private val json = Json { ignoreUnknownKeys = true }

        fun fs(bytes: Long): Long = (bytes * FILESYSTEM_FACTOR).toLong()

        fun parse(text: String): ProfileSizes = json.decodeFromString(serializer(), text)

        val bundled: ProfileSizes by lazy {
            val text = checkNotNull(ProfileSizes::class.java.getResourceAsStream(RESOURCE)) { "missing $RESOURCE" }
                .bufferedReader().use { it.readText() }
            parse(text)
        }
    }
}

/** Geschätzter Speicherbedarf eines Profils. */
data class SizeEstimate(
    val profile: InstallProfile,
    /** RootFS-Archiv + Pakete des Profils. */
    val downloadBytes: Long,
    /** Belegung nach Abschluss (inkl. pacman-Cache). */
    val installedBytes: Long,
    /** Höchste Belegung während der Installation (Archiv + entpacktes RootFS). */
    val peakBytes: Long,
    /** Mindestens freier Speicher vor dem Start (Spitze + Reserve). */
    val requiredFreeBytes: Long,
    val additionalPackages: Int,
    /** Stand der Paketdatenbanken, aus denen die Werte stammen. */
    val dataDate: String,
)
