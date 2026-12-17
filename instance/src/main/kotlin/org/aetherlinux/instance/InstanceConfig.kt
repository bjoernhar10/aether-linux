package org.aetherlinux.instance

import kotlinx.serialization.Serializable

/**
 * Bearbeitbare Konfiguration einer Instanz (ADR-034). Wird bei jedem Start
 * eines Gastprozesses angewendet: Umgebungsvariablen und DNS-Server über
 * die PRoot-Startumgebung, Hostname über `/etc/hostname` + `HOSTNAME`.
 * Keine Option gibt vor, Kernel- oder Init-Funktionen zu steuern.
 */
@Serializable
data class InstanceConfig(
    /** Hostname im Gast (nur Anzeige/Prompt; der Kernel-Hostname bleibt der von Android). */
    val hostname: String = DEFAULT_HOSTNAME,
    /** `LANG`, z. B. `de_DE.UTF-8`. Leer = Standard `C.UTF-8`. */
    val locale: String = "",
    /** `TZ`, z. B. `Europe/Berlin`. Leer = Zeitzone von Android übernehmen. */
    val timezone: String = "",
    /** Eigene DNS-Server; leer = Server des aktiven Android-Netzwerks. */
    val dnsServers: List<String> = emptyList(),
    /** Zusätzliche Umgebungsvariablen für alle Gastprozesse. */
    val environment: Map<String, String> = emptyMap(),
    /**
     * Optionales Autostart-Skript (bash), das beim Starten der Instanz als
     * überwachter PRoot-Prozess läuft und beim Stoppen beendet wird.
     */
    val autostart: String = "",
    /** Benutzer für das Autostart-Skript (`null` = Standardbenutzer der Instanz). */
    val autostartUser: String? = null,
    /**
     * Dürfen Server im Gast (z. B. `python -m http.server`) aus dem lokalen Netz
     * erreichbar sein? Standard `false`: PRoot bindet jeden Server an Loopback
     * (`--loopback-bind`, ADR-040). Die Desktop-Sitzung bleibt immer Loopback-only.
     */
    val lanServers: Boolean = false,
) {
    /** Liste von Fehlermeldungen; leer = gültig. */
    fun validate(): List<String> = buildList {
        if (!HOSTNAME.matches(hostname)) add("Ungültiger Hostname (a–z, 0–9, '-', max. 63 Zeichen)")
        if (locale.isNotEmpty() && !LOCALE.matches(locale)) add("Ungültige Locale (z. B. de_DE.UTF-8)")
        if (timezone.isNotEmpty() && !TIMEZONE.matches(timezone)) add("Ungültige Zeitzone (z. B. Europe/Berlin)")
        if (dnsServers.size > MAX_DNS) add("Höchstens $MAX_DNS DNS-Server")
        dnsServers.filterNot(::isIpAddress).forEach { add("Ungültige DNS-Adresse: $it") }
        if (environment.size > MAX_ENV) add("Höchstens $MAX_ENV Umgebungsvariablen")
        environment.forEach { (k, v) ->
            if (!ENV_NAME.matches(k)) add("Ungültiger Variablenname: $k")
            else if (k in RESERVED_ENV) add("$k wird von Aether Linux gesetzt und kann nicht überschrieben werden")
            if (v.any { it == '\u0000' || it == '\n' } || v.length > MAX_ENV_VALUE) add("Ungültiger Wert für $k")
        }
        if (autostart.length > MAX_AUTOSTART || autostart.contains('\u0000')) add("Autostart-Skript zu lang oder ungültig")
        if (autostartUser != null && !USER.matches(autostartUser)) add("Ungültiger Autostart-Benutzer")
    }

    val isValid: Boolean get() = validate().isEmpty()

    /** Umgebungsvariablen, die bei jedem Gastprozess gesetzt werden. */
    fun guestEnvironment(): Map<String, String> = buildMap {
        putAll(environment)
        if (locale.isNotEmpty()) put("LANG", locale)
        if (timezone.isNotEmpty()) put("TZ", timezone)
        put("HOSTNAME", hostname)
    }

    companion object {
        const val DEFAULT_HOSTNAME = "aether"
        const val MAX_DNS = 4
        const val MAX_ENV = 64
        const val MAX_ENV_VALUE = 4096
        const val MAX_AUTOSTART = 16 * 1024

        private val HOSTNAME = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")
        private val LOCALE = Regex("[A-Za-z]{1,8}(_[A-Za-z]{2})?(\\.[A-Za-z0-9-]{1,16})?(@[a-z]{1,16})?|C|POSIX|C\\.UTF-8")
        private val TIMEZONE = Regex("[A-Za-z0-9_+-]{1,32}(/[A-Za-z0-9_+-]{1,32}){0,2}")
        private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")
        private val USER = Regex("[a-z_][a-z0-9_-]{0,31}")

        /** Variablen, die die Laufzeit selbst verwaltet (PRoot, Pfade, Benutzer). */
        val RESERVED_ENV = setOf(
            "PATH", "HOME", "USER", "LOGNAME", "SHELL", "TERM", "TMPDIR", "LD_PRELOAD", "LD_LIBRARY_PATH",
            "PROOT_TMP_DIR", "PROOT_LOADER", "PROOT_LOADER_32", "PROOT_NO_SECCOMP", "DISPLAY", "XDG_RUNTIME_DIR",
        )

        fun isValidUserName(name: String): Boolean = USER.matches(name)

        /**
         * Übernahme der Konfiguration aus einer **externen** Sicherung (Import oder
         * Wiederherstellung aus einer Datei). Ungültige Werte werden verworfen; ein
         * Autostart-Skript und die Freigabe von Servern im lokalen Netz werden nie
         * ungefragt übernommen, weil sie ohne weiteres Zutun Code ausführen bzw. Dienste
         * öffnen würden. Liefert die übernommene Konfiguration und Hinweise für den Nutzer.
         */
        fun fromExternalBackup(config: InstanceConfig, fallback: InstanceConfig = InstanceConfig()): Pair<InstanceConfig, List<String>> {
            if (!config.isValid) return fallback to listOf("Konfiguration der Sicherung ungültig – Standardwerte verwendet")
            val notes = buildList {
                if (config.autostart.isNotBlank()) add("Autostart-Skript der Sicherung nicht übernommen (bitte prüfen und selbst eintragen)")
                if (config.lanServers) add("Freigabe von Servern im lokalen Netz nicht übernommen")
            }
            return config.copy(autostart = "", autostartUser = null, lanServers = false) to notes
        }

        fun isIpAddress(value: String): Boolean = isIpv4(value) || isIpv6(value)

        private fun isIpv4(v: String): Boolean {
            val parts = v.split('.')
            return parts.size == 4 && parts.all { p ->
                p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() <= 255 && (p == "0" || !p.startsWith("0"))
            }
        }

        private fun isIpv6(v: String): Boolean {
            if (v.isEmpty() || v.length > 39 || !v.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' }) return false
            val doubles = Regex("::").findAll(v).count()
            if (doubles > 1) return false
            val groups = v.split(':')
            val nonEmpty = groups.filter { it.isNotEmpty() }
            if (nonEmpty.any { it.length > 4 }) return false
            return if (doubles == 1) nonEmpty.size <= 7 else groups.size == 8 && nonEmpty.size == 8
        }
    }
}
