package org.aetherlinux.runtime.linux

import org.aetherlinux.rootfs.GuestFiles
import org.aetherlinux.runtime.api.GuestUser

/**
 * Linux-Benutzerverwaltung im Gast über die Werkzeuge der Distribution
 * (`useradd`, `userdel`). Benutzer sind unter PRoot eine Darstellung: alle
 * laufen unter derselben Android-UID, es gibt keine Rechtetrennung.
 */
object GuestUsers {

    fun isValidName(name: String): Boolean = GuestUser.NAME.matches(name) && name !in RESERVED

    /** Normale Benutzer (UID 1000–59999) aus /etc/passwd. */
    fun list(files: GuestFiles): List<GuestUser> =
        parsePasswd(files.readText("etc/passwd").orEmpty()).filter { it.uid in 1000..59999 }

    fun find(files: GuestFiles, name: String): GuestUser? =
        parsePasswd(files.readText("etc/passwd").orEmpty()).firstOrNull { it.name == name }

    fun parsePasswd(text: String): List<GuestUser> = text.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { line ->
            val f = line.split(':')
            if (f.size < 7) return@mapNotNull null
            runCatching { GuestUser(f[0], f[2].toInt(), f[3].toInt(), f[5].ifEmpty { "/" }, f[6].ifEmpty { "/bin/sh" }) }.getOrNull()
        }
        .toList()

    /** Legt einen Benutzer mit Home-Verzeichnis an, Mitglied von `wheel`. */
    fun createUserScript(name: String): String {
        require(isValidName(name)) { "invalid user name: $name" }
        return "id -u $name >/dev/null 2>&1 || useradd --create-home --groups wheel --shell /bin/bash $name; id $name"
    }

    fun deleteUserScript(name: String): String {
        require(isValidName(name)) { "invalid user name: $name" }
        return "userdel --remove $name"
    }

    /** Login-Shells, die die App als Standard-Shell anbietet. */
    enum class LoginShell(val path: String, val packageName: String, val title: String) {
        BASH("/bin/bash", "bash", "Bash"),
        ZSH("/usr/bin/zsh", "zsh", "Zsh"),
        FISH("/usr/bin/fish", "fish", "Fish"),
        ;

        companion object {
            fun of(path: String): LoginShell? = entries.firstOrNull { it.path == path || it.path.substringAfterLast('/') == path.substringAfterLast('/') }
        }
    }

    /**
     * Installiert [shell] (falls nötig) und setzt sie als Login-Shell von [name]
     * (`usermod --shell`, keine Passwortabfrage wie bei `chsh`).
     */
    fun changeShellScript(name: String, shell: LoginShell): String {
        require(name == "root" || isValidName(name)) { "invalid user name: $name" }
        return PackageProfiles.installScript(listOf(shell.packageName)) +
            " && { grep -qx '${shell.path}' /etc/shells || echo '${shell.path}' >> /etc/shells; }" +
            " && usermod --shell ${shell.path} $name && getent passwd $name"
    }

    private val RESERVED = setOf("root", "bin", "daemon", "mail", "ftp", "http", "nobody", "dbus", "alpm")
}
