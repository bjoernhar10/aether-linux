package org.aetherlinux.rootfs

import java.io.File
import java.security.SecureRandom

/**
 * Host-seitige Anpassungen eines frisch entpackten Arch-Linux-ARM-RootFS an
 * den Betrieb unter PRoot (ADR-020). Alle Änderungen sind Konfiguration –
 * keine Binärdatei wird verändert oder ersetzt.
 */
class ArchConfigurator(
    private val mirrors: List<String> = ArchLinuxArm.HTTPS_MIRRORS,
    private val hostname: String = DEFAULT_HOSTNAME,
) {

    fun configure(rootfs: File, nameservers: List<String>) {
        val files = GuestFiles(rootfs)
        writeResolvConf(files, nameservers)
        files.writeText("etc/hosts", HOSTS.replace("@HOST@", hostname))
        files.writeText("etc/hostname", "$hostname\n")
        files.writeText("etc/locale.conf", "LANG=C.UTF-8\n")
        files.writeText("etc/pacman.d/mirrorlist", mirrorlist())
        files.readText("etc/pacman.conf")?.let { files.writeText("etc/pacman.conf", patchPacmanConf(it)) }
        files.readText("etc/nsswitch.conf")?.let { files.writeText("etc/nsswitch.conf", patchNsswitch(it)) }
        if (files.readText("etc/machine-id").isNullOrBlank()) files.writeText("etc/machine-id", randomMachineId() + "\n", 0b100_100_100)
        files.writeText("etc/profile.d/aether.sh", PROFILE_SCRIPT)
        refreshHelpers(files)
        files.createDirectories("var/lib/aether")
    }

    /** Schreibt `/etc/resolv.conf` (vor jedem Sitzungsstart, Netzwechsel ändern die Server). */
    /**
     * Von der App mitgelieferte Gast-Hilfsprogramme. Wird bei jedem Start
     * aufgerufen, damit bestehende Instanzen nach einem App-Update die
     * aktuelle Fassung erhalten; geschrieben wird nur bei Abweichung.
     */
    fun refreshHelpers(files: GuestFiles) {
        if (files.readText(AUR_HELPER) != AurSupport.GUEST_BUILD_SCRIPT) {
            files.writeText(AUR_HELPER, AurSupport.GUEST_BUILD_SCRIPT, 0b111_101_101)
        }
        if (files.readText(DesktopSupport.GUEST_PATH) != DesktopSupport.GUEST_SCRIPT) {
            files.writeText(DesktopSupport.GUEST_PATH, DesktopSupport.GUEST_SCRIPT, 0b111_101_101)
        }
        if (files.readText(DesktopSupport.PROFILE_PATH) != DesktopSupport.PROFILE_SCRIPT) {
            files.writeText(DesktopSupport.PROFILE_PATH, DesktopSupport.PROFILE_SCRIPT)
        }
        for ((path, text) in DesktopSupport.PLASMA_SOURCES) {
            if (files.readText(path) != text) files.writeText(path, text)
        }
    }

    /**
     * Setzt den Hostnamen der Instanz in `/etc/hostname` und die
     * `127.0.1.1`-Zeile in `/etc/hosts`; übrige Einträge bleiben erhalten.
     * Geschrieben wird nur bei Abweichung. (Der Kernel-Hostname – `uname -n` –
     * bleibt der von Android; PRoot kann ihn nicht ändern.)
     */
    fun applyHostname(files: GuestFiles, hostname: String) {
        require(HOSTNAME.matches(hostname)) { "invalid hostname" }
        if (files.readText("etc/hostname")?.trim() != hostname) files.writeText("etc/hostname", "$hostname\n")
        val hosts = files.readText("etc/hosts") ?: HOSTS.replace("@HOST@", hostname)
        val updated = updateHosts(hosts, hostname)
        if (updated != files.readText("etc/hosts")) files.writeText("etc/hosts", updated)
    }

    fun writeResolvConf(files: GuestFiles, nameservers: List<String>) {
        val servers = nameservers.filter { NAMESERVER.matches(it) }.distinct().take(3).ifEmpty { FALLBACK_NAMESERVERS }
        val text = buildString {
            append("# Von Aether Linux erzeugt (DNS-Server des aktiven Android-Netzwerks).\n")
            append("# Wird bei jedem Sitzungsstart überschrieben.\n")
            servers.forEach { append("nameserver ").append(it).append('\n') }
        }
        files.writeText("etc/resolv.conf", text)
    }

    fun mirrorlist(): String = buildString {
        append("# Von Aether Linux erzeugt: offizielle Arch-Linux-ARM-Spiegel mit HTTPS.\n")
        append("# Pakete sind zusätzlich per OpenPGP signiert (pacman SigLevel).\n")
        mirrors.forEach { append("Server = ").append(it).append("/\$arch/\$repo\n") }
    }

    companion object {
        const val DEFAULT_HOSTNAME = "aether"
        const val AUR_HELPER = "usr/local/bin/aether-aur-build"

        /**
         * Nur genutzt, wenn Android keine DNS-Server meldet (z. B. kein Netz beim
         * Start). Quad9 und Cloudflare, siehe docs/DECISIONS.md ADR-020.
         */
        val FALLBACK_NAMESERVERS = listOf("9.9.9.9", "1.1.1.1")

        private val NAMESERVER = Regex("""[0-9.]{7,15}|[0-9a-fA-F:]{2,39}""")

        private const val HOSTS = "127.0.0.1\tlocalhost\n::1\t\tlocalhost\n127.0.1.1\t@HOST@\n"

        private val PROFILE_SCRIPT = """
            |# Von Aether Linux erzeugt.
            |# PRoot-Umgebung: kein systemd, keine Kernelmodule, keine echten Benutzerrechte.
            |export AETHER_LINUX=1
            |[ -z "${'$'}TMPDIR" ] && export TMPDIR=/tmp
            |""".trimMargin()

        /**
         * Passt `pacman.conf` an PRoot an:
         * - Sandbox aus (`DisableSandboxFilesystem`/`DisableSandboxSyscalls`, pacman
         *   ≥ 7.1; `DisableSandbox` in 7.0): pacman schränkt den Download-Prozess per
         *   Landlock und seccomp ein. Landlock-Regeln würden unter PRoot auf
         *   Host-Pfade wirken; der Android-seccomp-Filter kann die Aufrufe blockieren.
         * - `CheckSpace` aus: liest Einhängepunkte aus /proc/self/mounts, die unter
         *   PRoot nicht zum Gast-Dateisystem passen.
         * - `DownloadUser` aus: der Rechtewechsel ist unter PRoot nur simuliert und
         *   bringt keine Isolation (alle Gast-Prozesse laufen unter der App-UID).
         */
        fun patchPacmanConf(original: String): String {
            val lines = original.lines().toMutableList()
            fun keyOf(line: String): String? = line.trim().removePrefix("#").trim().split(Regex("\\s|=")).firstOrNull()
            fun uncomment(key: String): Boolean {
                val idx = lines.indexOfFirst { keyOf(it) == key }
                if (idx < 0) return false
                lines[idx] = key
                return true
            }
            fun comment(key: String) {
                for (i in lines.indices) {
                    val t = lines[i].trim()
                    if (!t.startsWith("#") && keyOf(t) == key) lines[i] = "#${lines[i]}  # aether: unter PRoot deaktiviert"
                }
            }
            val found = SANDBOX_KEYS.map { uncomment(it) }.any { it }
            if (!found) {
                val options = lines.indexOfFirst { it.trim() == "[options]" }
                val at = if (options >= 0) options + 1 else 0
                lines.addAll(at, listOf("DisableSandboxFilesystem", "DisableSandboxSyscalls"))
            }
            comment("CheckSpace")
            comment("DownloadUser")
            return lines.joinToString("\n")
        }

        /**
         * Namensauflösung ohne systemd: `resolve`/`mymachines` setzen laufende
         * systemd-Dienste voraus, die es unter PRoot nicht gibt. Übrig bleibt
         * die klassische Reihenfolge Datei → eigener Hostname → DNS (resolv.conf).
         */
        private val HOSTNAME = Regex("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")

        internal fun updateHosts(hosts: String, hostname: String): String {
            val line = "127.0.1.1\t$hostname"
            val lines = hosts.lines().dropLastWhile { it.isEmpty() }
            val replaced = lines.map { if (it.trimStart().startsWith("127.0.1.1")) line else it }
            val result = if (replaced.any { it == line }) replaced else replaced + line
            return result.joinToString("\n", postfix = "\n")
        }

        fun patchNsswitch(original: String): String = original.lines().joinToString("\n") { line ->
            if (line.trimStart().startsWith("hosts:")) "hosts: files myhostname dns" else line
        }

        private val SANDBOX_KEYS = listOf("DisableSandboxFilesystem", "DisableSandboxSyscalls", "DisableSandbox")

        private fun randomMachineId(): String {
            val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
