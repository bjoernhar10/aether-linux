package org.aetherlinux.rootfs

/** Herkunft eines RootFS-Archivs (ADR-004: offiziell + signaturgeprüft). */
data class RootfsSource(
    val id: String,
    val displayName: String,
    val archiveUrl: String,
    val signatureUrl: String,
    val architecture: String,
) {
    init {
        require(archiveUrl.startsWith("https://") || archiveUrl.startsWith("http://os.archlinuxarm.org/")) {
            "archive URL must use HTTPS or the official ALARM mirror (integrity via GPG): $archiveUrl"
        }
    }

    companion object {
        /**
         * Offizielles Arch-Linux-ARM-Tarball. Der Hauptserver liefert über HTTP;
         * die Integrität wird deshalb ausschließlich über die GPG-Signatur
         * gegen einen gepinnten Schlüssel sichergestellt (Phase 3).
         */
        val ARCH_LINUX_ARM_AARCH64 = RootfsSource(
            id = "archlinuxarm-aarch64",
            displayName = "Arch Linux ARM (aarch64)",
            archiveUrl = "http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz",
            signatureUrl = "http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz.sig",
            architecture = "aarch64",
        )
    }
}
