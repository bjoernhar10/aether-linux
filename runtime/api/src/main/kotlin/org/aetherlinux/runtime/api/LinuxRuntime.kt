package org.aetherlinux.runtime.api

/** Verfügbarkeit eines Runtime-Backends auf diesem Gerät. */
sealed interface RuntimeAvailability {
    data object Available : RuntimeAvailability
    data class Unavailable(val reason: String) : RuntimeAvailability
}

/** Ein Befehl, der *innerhalb* der Linux-Umgebung ausgeführt werden soll. */
data class GuestCommand(
    val argv: List<String>,
    val workingDirectory: String = "/root",
    val environment: Map<String, String> = emptyMap(),
) {
    init {
        require(argv.isNotEmpty()) { "argv must not be empty" }
        require(workingDirectory.startsWith("/")) { "guest working directory must be absolute" }
    }
}

/**
 * Austauschbares Backend für die Linux-Umgebung (ADR-003). Heute: PRoot.
 * Später denkbar: QEMU-System-Emulation oder Namespaces.
 */
interface LinuxRuntime {
    val id: String
    suspend fun availability(): RuntimeAvailability

    /** Übersetzt einen Gast-Befehl in einen Host-Prozess. */
    fun prepare(rootfs: java.io.File, command: GuestCommand): LaunchSpec
}
