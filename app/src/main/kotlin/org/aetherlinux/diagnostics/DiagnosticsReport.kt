package org.aetherlinux.diagnostics

import java.io.File

/**
 * Textformat des Diagnoseberichts. Reine Funktionen, damit Kürzen und Schwärzen ohne
 * Android getestet werden können; das Sammeln übernimmt [DiagnosticsCollector].
 */
object DiagnosticsReport {
    data class Section(val title: String, val lines: List<String>)

    private val SECRET = Regex("""(?i)\b(password|passwd|passwort|kennwort|token|secret|api[_-]?key|authorization)\b(\s*[:=]\s*)(\S+)""")

    fun render(header: List<String>, sections: List<Section>): String = redact(
        buildString {
            header.forEach { appendLine(it) }
            sections.forEach { section ->
                appendLine()
                appendLine("== ${section.title} ==")
                if (section.lines.isEmpty()) appendLine("(leer)") else section.lines.forEach { appendLine(it) }
            }
        },
    )

    /** Ersetzt Werte hinter Schlüsselwörtern wie `password=` oder `token:`. */
    fun redact(text: String): String = SECRET.replace(text) { m -> "${m.groupValues[1]}${m.groupValues[2]}<entfernt>" }

    /** Letzte [maxLines] Zeilen einer Textdatei, oder ein Hinweis, warum es keine gibt. */
    fun tail(file: File, maxLines: Int): List<String> = when {
        !file.isFile -> listOf("(nicht vorhanden: ${file.name})")
        else -> runCatching {
            val lines = file.readLines()
            if (lines.size <= maxLines) lines else listOf("… ${lines.size - maxLines} ältere Zeilen ausgelassen") + lines.takeLast(maxLines)
        }.getOrElse { listOf("(nicht lesbar: ${it.javaClass.simpleName})") }
    }

    fun bytes(value: Long?): String = when {
        value == null -> "unbekannt"
        value >= 1L shl 30 -> "%.1f GiB".format(java.util.Locale.ROOT, value / (1L shl 30).toDouble())
        else -> "%.0f MiB".format(java.util.Locale.ROOT, value / (1L shl 20).toDouble())
    }
}
