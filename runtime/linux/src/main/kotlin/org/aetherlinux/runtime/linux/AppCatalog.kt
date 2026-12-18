package org.aetherlinux.runtime.linux

/**
 * Desktop-Anwendungen, die die App auf Wunsch installiert (ADR-047). Nur Pakete aus den offiziellen
 * Arch-Linux-ARM-Quellen; ob eines für aarch64 existiert, prüft die App zur Laufzeit (`pacman -Si`).
 * [desktopIds]: .desktop-Dateien, über die die Anwendung gestartet wird.
 */
data class CatalogApp(
    val id: String,
    val title: String,
    val packages: List<String>,
    val desktopIds: List<String>,
    /** Teil der Desktop-Grundausstattung: wird nicht über die Anwendungsverwaltung entfernt. */
    val core: Boolean = false,
    /** Bekannte Einschränkung unter PRoot (wird vor der Installation angezeigt). */
    val note: String? = null,
)

object AppCatalog {
    val APPS = listOf(
        CatalogApp("dolphin", "Dolphin", listOf("dolphin"), listOf("org.kde.dolphin.desktop"), core = true),
        CatalogApp("konsole", "Konsole", listOf("konsole"), listOf("org.kde.konsole.desktop"), core = true),
        CatalogApp("kate", "Kate", listOf("kate"), listOf("org.kde.kate.desktop"), core = true),
        CatalogApp("firefox", "Firefox", listOf("firefox"), listOf("firefox.desktop")),
        CatalogApp(
            "chromium", "Chromium", listOf("chromium"), listOf("chromium.desktop"),
            note = "Chromium braucht für seine Sandbox Benutzer-Namespaces, die PRoot unter Android nicht bereitstellt. " +
                "Aether schaltet die Sandbox nicht ab; startet Chromium nicht, steht der Grund im Startprotokoll.",
        ),
        CatalogApp("libreoffice", "LibreOffice", listOf("libreoffice-fresh"), listOf("libreoffice-startcenter.desktop", "startcenter.desktop")),
        CatalogApp("gimp", "GIMP", listOf("gimp"), listOf("gimp.desktop", "org.gimp.GIMP.desktop")),
        CatalogApp("krita", "Krita", listOf("krita"), listOf("org.kde.krita.desktop")),
        CatalogApp("filezilla", "FileZilla", listOf("filezilla"), listOf("filezilla.desktop")),
    )

    /** Angefragt, aber ohne aarch64-Paket in den offiziellen Quellen – wird nicht angeboten. */
    val UNAVAILABLE = mapOf(
        "Visual Studio Code / Code - OSS" to "Kein aarch64-Paket in Arch Linux ARM (code, code-oss und electron fehlen). " +
            "Fremde Binärpakete installiert Aether nicht; als Code-Editor ist Kate vorhanden.",
    )

    private val PACKAGE = Regex("[a-z0-9@_+][a-z0-9@._+-]{0,99}")

    init {
        require(APPS.all { a -> a.packages.all { PACKAGE.matches(it) } })
    }

    /** `pacman -Syu`: Arch unterstützt keine Teilaktualisierungen. */
    fun installScript(app: CatalogApp): String = PackageProfiles.installScript(app.packages)

    /** Entfernt die Pakete samt nicht mehr benötigter Abhängigkeiten; Konfiguration im Home bleibt. */
    fun removeScript(app: CatalogApp): String {
        require(!app.core) { "core app" }
        return "pacman -Rns --noconfirm " + app.packages.joinToString(" ")
    }

    /** Gibt die verfügbaren (`A:`) und installierten (`I:`) Pakete des Katalogs zeilenweise aus. */
    fun statusScript(): String {
        val names = APPS.flatMap { it.packages }.joinToString(" ")
        // Zwei pacman-Aufrufe statt zwei je Paket (unter PRoot teuer); LC_ALL=C für das Feld „Name“.
        return "export LC_ALL=C; pacman -Si $names 2>/dev/null | sed -n 's/^Name *: */A:/p'; " +
            "pacman -Q $names 2>/dev/null | sed 's/^\\([^ ]*\\) .*/I:\\1/'; true"
    }

    data class Status(val available: Set<String>, val installed: Set<String>)

    fun parseStatus(lines: List<String>) = Status(
        lines.filter { it.startsWith("A:") }.map { it.drop(2) }.toSet(),
        lines.filter { it.startsWith("I:") }.map { it.drop(2) }.toSet(),
    )
}

/**
 * Fortschritt aus der pacman-Ausgabe (ohne Terminal). Mit TTY zählt pacman „(3/12) installing …“;
 * ohne TTY (wie in der App) nur „Packages (12) …“ und je Paket „x downloading...“ bzw.
 * „installing x...“ – daraus wird gezählt. Je Auftrag eine Instanz; null für Zeilen ohne Information.
 */
class PacmanProgress {
    data class Step(val phase: String, val current: Int?, val total: Int?) {
        val fraction: Float? get() = if (current != null && total != null && total > 0) minOf(1f, current.toFloat() / total) else null
    }

    private var total: Int? = null
    private var downloaded = 0
    private var changed = 0

    fun parse(line: String): Step? {
        val t = line.trim()
        COUNTER.find(t)?.let { m ->
            val phase = when (m.groupValues[3]) {
                "checking" -> if ("keys" in t || "keyring" in t) "Schlüssel prüfen" else if ("integrity" in t) "Pakete prüfen" else "Prüfen"
                "loading" -> "Pakete laden"
                "installing", "upgrading", "reinstalling", "downgrading" -> "Installieren"
                "removing" -> "Entfernen"
                else -> null
            } ?: return null
            return Step(phase, m.groupValues[1].trim().toInt(), m.groupValues[2].toInt())
        }
        PACKAGES.find(t)?.let { total = it.groupValues[1].toInt(); return null }
        if (t.endsWith(" downloading...")) return Step("Herunterladen", ++downloaded, total)
        CHANGE.find(t)?.let { m ->
            return Step(if (m.groupValues[1] == "removing") "Entfernen" else "Installieren", ++changed, total)
        }
        return when {
            t.startsWith(":: Synchronizing package databases") -> Step("Paketlisten aktualisieren", null, null)
            t.startsWith(":: Starting full system upgrade") -> Step("Aktualisierungen suchen", null, null)
            t.startsWith("resolving dependencies") -> Step("Abhängigkeiten auflösen", null, null)
            t.startsWith(":: Retrieving packages") -> Step("Herunterladen", 0, total)
            t.startsWith(":: Running post-transaction hooks") -> Step("Abschließen", null, null)
            t.startsWith("checking dependencies") -> Step("Abhängigkeiten prüfen", null, null)
            t.startsWith("checking package integrity") -> Step("Pakete prüfen", null, null)
            else -> null
        }
    }

    private companion object {
        val COUNTER = Regex("^\\((\\s*\\d+)/(\\d+)\\)\\s+(\\S+)")
        val PACKAGES = Regex("^Packages \\((\\d+)\\)")
        val CHANGE = Regex("^(installing|upgrading|reinstalling|downgrading|removing) \\S+\\.\\.\\.$")
    }
}
