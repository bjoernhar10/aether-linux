package org.aetherlinux.engine.desktop

/**
 * Ergebnis von `aether-desktop check` im Gast: fehlende Programme der
 * Openbox-Sitzung, der Plasma-Sitzung (inkl. Bibliotheken für die Hilfsprogramme)
 * und der optionalen Audio-Brücke, nutzbarer DRM-Render-Node
 * (Voraussetzung für Hardwarebeschleunigung) und TigerVNC-Version.
 */
data class DesktopCheck(
    val missing: List<String>,
    val audioMissing: List<String>,
    val renderNode: String?,
    val tigerVnc: String?,
    val plasmaMissing: List<String> = emptyList(),
) {
    fun missingFor(session: DesktopSessionType): List<String> =
        if (session == DesktopSessionType.PLASMA) plasmaMissing else missing

    fun installed(session: DesktopSessionType): Boolean = missingFor(session).isEmpty()
    val audioInstalled: Boolean get() = audioMissing.isEmpty()

    /** Hardwarebeschleunigung nur mit nachgewiesen nutzbarem Render-Node (ADR-032). */
    val hardwareAcceleration: Boolean get() = renderNode != null

    companion object {
        /** Liest die `KEY=wert`-Zeilen; fehlt `MISSING`, ist die Ausgabe ungültig. */
        fun parse(lines: List<String>): DesktopCheck? {
            val values = lines.mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
            }.toMap()
            val missing = values["MISSING"] ?: return null
            val plasmaMissing = values["PLASMA_MISSING"] ?: return null
            fun words(v: String?) = v.orEmpty().split(' ').filter(String::isNotBlank)
            return DesktopCheck(
                missing = words(missing),
                audioMissing = words(values["AUDIO_MISSING"]),
                renderNode = values["RENDER_NODE"]?.takeIf(String::isNotBlank),
                tigerVnc = values["TIGERVNC"]?.takeIf(String::isNotBlank),
                plasmaMissing = words(plasmaMissing),
            )
        }
    }
}
