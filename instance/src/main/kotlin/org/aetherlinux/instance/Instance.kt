package org.aetherlinux.instance

import kotlinx.serialization.Serializable

@Serializable
enum class InstanceState { NOT_INSTALLED, INSTALLING, READY, BROKEN }

/** Eine Linux-Installation (ein RootFS) mit eigenen Einstellungen. */
@Serializable
data class Instance(
    val id: String,
    val name: String,
    val sourceId: String,
    val createdAtMillis: Long,
    val state: InstanceState = InstanceState.NOT_INSTALLED,
    /** Standard-Linux-Benutzer für Terminal-Sitzungen (`null` = root). */
    val defaultUser: String? = null,
    /** Letzte Fehlermeldung (bei [InstanceState.BROKEN]). */
    val lastError: String? = null,
    /** Bearbeitbare Konfiguration (Hostname, Locale, DNS, Umgebung, Autostart). */
    val config: InstanceConfig = InstanceConfig(),
) {
    init {
        require(ID_PATTERN.matches(id)) { "invalid instance id: $id" }
        require(isValidName(name)) { "invalid instance name" }
    }

    companion object {
        /** Ids werden als Verzeichnisnamen verwendet – daher streng. */
        val ID_PATTERN = Regex("[a-z0-9][a-z0-9-]{0,39}")
        const val MAX_NAME_LENGTH = 64

        fun isValidName(name: String): Boolean =
            name.isNotBlank() && name.length <= MAX_NAME_LENGTH && name.none { it.isISOControl() }

        /** Leitet aus einem Anzeigenamen eine gültige, eindeutige Id ab. */
        fun deriveId(name: String, taken: Set<String>): String {
            val base = name.lowercase()
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(32)
                .ifEmpty { "instance" }
            if (base !in taken) return base
            var n = 2
            while ("$base-$n" in taken) n++
            return "$base-$n"
        }
    }
}
