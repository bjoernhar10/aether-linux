package org.aetherlinux.rootfs

/**
 * Herkunft eines RootFS-Archivs (ADR-004, ADR-018): offizielles Archiv,
 * ausschließlich über HTTPS, Integrität über eine abgelöste OpenPGP-Signatur
 * gegen einen gepinnten Schlüssel.
 *
 * [mirrors] sind Basis-URLs; Archiv und Signatur liegen jeweils unter
 * `<mirror>/<archivePath>` bzw. `<mirror>/<archivePath>.sig`. Spiegel werden
 * der Reihe nach probiert – wer das Archiv ausliefert, ist unerheblich,
 * solange die Signatur stimmt.
 */
data class RootfsSource(
    val id: String,
    val displayName: String,
    val mirrors: List<String>,
    val archivePath: String,
    val architecture: String,
    /** Fingerabdruck des Schlüssels, der das Archiv signieren muss (40 Hex-Zeichen). */
    val signingKeyFingerprint: String,
    /** Klassenpfad-Ressource mit dem öffentlichen Schlüssel (ASCII-armored). */
    val signingKeyResource: String,
) {
    init {
        require(mirrors.isNotEmpty()) { "at least one mirror required" }
        mirrors.forEach { require(it.startsWith("https://") && !it.endsWith("/")) { "mirror must be https without trailing slash: $it" } }
        require(!archivePath.startsWith("/") && ".." !in archivePath) { "invalid archive path" }
        require(FINGERPRINT.matches(signingKeyFingerprint)) { "fingerprint must be 40 upper-case hex chars" }
    }

    val archiveFileName: String get() = archivePath.substringAfterLast('/')
    fun archiveUrl(mirror: String): String = "$mirror/$archivePath"
    fun signatureUrl(mirror: String): String = "$mirror/$archivePath.sig"

    companion object {
        private val FINGERPRINT = Regex("[0-9A-F]{40}")

        /**
         * Offizielles Arch-Linux-ARM-AArch64-Archiv („Multi-platform“).
         *
         * `os.archlinuxarm.org` und `mirror.archlinuxarm.org` liefern nur HTTP
         * (Zertifikat passt nicht zum Hostnamen, geprüft 2026-12-16). Die hier
         * gelisteten offiziellen Spiegel (archlinuxarm.org/about/mirrors) haben
         * gültige HTTPS-Zertifikate.
         *
         * Schlüssel: „Arch Linux ARM Build System <builder@archlinuxarm.org>“,
         * laut archlinuxarm.org/about/downloads der Release-Schlüssel; identisch
         * mit dem Eintrag in `archlinuxarm-keyring` (archlinuxarm-trusted).
         */
        val ARCH_LINUX_ARM_AARCH64 = RootfsSource(
            id = "archlinuxarm-aarch64",
            displayName = "Arch Linux ARM (aarch64)",
            mirrors = ArchLinuxArm.HTTPS_MIRRORS,
            archivePath = "os/ArchLinuxARM-aarch64-latest.tar.gz",
            architecture = "aarch64",
            signingKeyFingerprint = "68B3537F39A313B3E574D06777193F152BDBE6A6",
            signingKeyResource = "/org/aetherlinux/rootfs/keys/archlinuxarm-builder.asc",
        )
    }
}

/** Gemeinsame Daten zu Arch Linux ARM. */
object ArchLinuxArm {
    /** Offizielle Spiegel mit gültigem HTTPS (geprüft 2026-12-16). */
    val HTTPS_MIRRORS = listOf(
        "https://de3.mirror.archlinuxarm.org",
        "https://ca.us.mirror.archlinuxarm.org",
        "https://fl.us.mirror.archlinuxarm.org",
        "https://mi.us.mirror.archlinuxarm.org",
    )
}
