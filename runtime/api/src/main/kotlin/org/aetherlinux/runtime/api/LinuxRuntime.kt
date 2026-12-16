package org.aetherlinux.runtime.api

/** Verfügbarkeit eines Runtime-Backends auf diesem Gerät. */
sealed interface RuntimeAvailability {
    data object Available : RuntimeAvailability
    data class Unavailable(val reason: String) : RuntimeAvailability
}

/**
 * Linux-Benutzer, unter dem ein Gast-Befehl läuft.
 *
 * Unter PRoot ist das eine *Darstellung*: alle Gast-Prozesse laufen unter der
 * Android-UID der App. Es gibt keine Rechtetrennung zwischen Gast-Benutzern.
 */
data class GuestUser(
    val name: String,
    val uid: Int,
    val gid: Int,
    val home: String,
    val shell: String = "/bin/bash",
) {
    init {
        require(NAME.matches(name)) { "invalid user name: $name" }
        require(uid >= 0 && gid >= 0) { "uid/gid must not be negative" }
        require(home.startsWith("/") && shell.startsWith("/")) { "home and shell must be absolute" }
    }

    val isRoot: Boolean get() = uid == 0

    companion object {
        val NAME = Regex("[a-z_][a-z0-9_-]{0,31}")
        val ROOT = GuestUser("root", 0, 0, "/root")
    }
}

/** Ein Befehl, der *innerhalb* der Linux-Umgebung ausgeführt werden soll. */
data class GuestCommand(
    val argv: List<String>,
    val user: GuestUser = GuestUser.ROOT,
    val workingDirectory: String = user.home,
    val environment: Map<String, String> = emptyMap(),
) {
    init {
        require(argv.isNotEmpty()) { "argv must not be empty" }
        require(workingDirectory.startsWith("/")) { "guest working directory must be absolute" }
    }

    companion object {
        /** Login-Shell (liest /etc/profile und ~/.bash_profile). */
        fun loginShell(user: GuestUser = GuestUser.ROOT) = GuestCommand(listOf(user.shell, "--login"), user)

        /** Nicht-interaktives Skript über bash -c. */
        fun script(script: String, user: GuestUser = GuestUser.ROOT) =
            GuestCommand(listOf("/bin/bash", "-c", script), user)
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
