package org.aetherlinux.runtime.linux

import java.nio.file.Files
import java.nio.file.LinkOption
import org.aetherlinux.rootfs.GuestFiles

/**
 * Liest die Anwendungen (`.desktop`-Dateien, XDG Desktop Entry) eines RootFS vom Host aus (ADR-047).
 * Nur reguläre Dateien (keine Symlinks, die aus dem RootFS zeigen könnten), höchstens 64 KiB.
 * Die Datei im Home des Benutzers verdeckt eine gleichnamige des Systems (auch mit Hidden=true).
 * shortcut: Unterverzeichnisse (ID mit „-“) werden nicht gelesen; Arch legt keine an.
 */
object DesktopEntries {
    data class Entry(
        val id: String,
        val name: String,
        val comment: String?,
        val categories: List<String>,
        val terminal: Boolean,
        /** Gastpfad der Datei. */
        val path: String,
    )

    fun list(files: GuestFiles, home: String, desktop: String = "KDE", language: String = "de"): List<Entry> {
        val byId = LinkedHashMap<String, Entry?>()
        // Spätere Verzeichnisse haben Vorrang (Home zuletzt).
        for (dir in listOf("/usr/share/applications", "/usr/local/share/applications", "$home/.local/share/applications")) {
            val hostDir = runCatching { files.resolve(dir) }.getOrNull() ?: continue
            if (!Files.isDirectory(hostDir, LinkOption.NOFOLLOW_LINKS)) continue
            val names = runCatching { Files.list(hostDir).use { s -> s.map { it.fileName.toString() }.toList() } }.getOrDefault(emptyList())
            for (name in names.filter { it.endsWith(".desktop") }.sorted()) {
                val host = hostDir.resolve(name)
                if (!Files.isRegularFile(host, LinkOption.NOFOLLOW_LINKS) || Files.size(host) > MAX_BYTES) continue
                val text = runCatching { files.readText("$dir/$name") }.getOrNull() ?: continue
                byId[name] = parse(name, "$dir/$name", text, desktop, language)
            }
        }
        return byId.values.filterNotNull().sortedBy { it.name.lowercase() }
    }

    /** Null, wenn der Eintrag nicht im Menü erscheinen soll. */
    fun parse(id: String, path: String, text: String, desktop: String = "KDE", language: String = "de"): Entry? {
        val keys = HashMap<String, String>()
        var inMain = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("[")) {
                inMain = line == "[Desktop Entry]"
                continue
            }
            if (!inMain || line.startsWith("#")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            keys.putIfAbsent(line.substring(0, eq).trim(), line.substring(eq + 1).trim())
        }
        fun bool(k: String) = keys[k].equals("true", ignoreCase = true)
        fun localized(k: String) = keys["$k[$language]"] ?: keys[k]
        fun list(k: String) = keys[k]?.split(';')?.filter { it.isNotBlank() }.orEmpty()
        if (keys["Type"] != "Application" || keys["Exec"].isNullOrBlank() || bool("NoDisplay") || bool("Hidden")) return null
        if (list("OnlyShowIn").let { it.isNotEmpty() && desktop !in it } || desktop in list("NotShowIn")) return null
        val name = localized("Name")?.takeIf { it.isNotBlank() } ?: return null
        return Entry(id, name, localized("Comment") ?: localized("GenericName"), list("Categories"), bool("Terminal"), path)
    }

    private const val MAX_BYTES = 64 * 1024L
}
