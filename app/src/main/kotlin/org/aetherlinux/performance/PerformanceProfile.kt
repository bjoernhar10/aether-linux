package org.aetherlinux.performance

import org.aetherlinux.desktop.DesktopSettings
import org.aetherlinux.desktop.ImageQuality
import org.aetherlinux.desktop.ResolutionLimit
import org.aetherlinux.engine.desktop.DesktopEffects
import org.aetherlinux.engine.terminal.TerminalSettings

/**
 * Leistungsprofile (ADR-041): Voreinstellungen für die Stellschrauben, die
 * den Ressourcenverbrauch tatsächlich bestimmen – gerenderte Desktop-Fläche
 * (llvmpipe rendert auf der CPU), Renderanteil (Bildqualität), Bildrate,
 * KDE-Animationen, KWin-Effekte (ADR-046) und Terminal-Scrollback. Ein Profil schreibt nur diese Werte; jede Einstellung
 * bleibt danach einzeln änderbar. Gespeichert wird kein Profil: Es gilt als
 * aktiv, solange alle seine Werte eingestellt sind ([matching]).
 */
enum class PerformanceProfile(
    val title: String,
    val summary: String,
    val resolution: ResolutionLimit,
    val frameRate: Int,
    val animations: Boolean,
    val scrollbackLines: Int,
    val quality: ImageQuality,
    val effects: DesktopEffects,
) {
    BATTERY_SAVER(
        "Akku sparen", "bis 1280×800, Rendern mit 75 %, 15 fps, keine Effekte und Animationen, 1 000 Zeilen Scrollback",
        ResolutionLimit.LOW, 15, false, 1_000, ImageQuality.BALANCED, DesktopEffects.OFF,
    ),
    BALANCED(
        "Ausgewogen", "bis 1920×1200, 30 fps, reduzierte Effekte, keine Animationen, 5 000 Zeilen Scrollback",
        ResolutionLimit.MEDIUM, 30, false, 5_000, ImageQuality.HIGH, DesktopEffects.REDUCED,
    ),
    PERFORMANCE(
        "Leistung", "Bildschirmauflösung, 60 fps, alle Effekte und Animationen, 20 000 Zeilen Scrollback",
        ResolutionLimit.NATIVE, 60, true, 20_000, ImageQuality.HIGH, DesktopEffects.FULL,
    ),
    ;

    fun applyTo(d: DesktopSettings) =
        d.copy(resolution = resolution, frameRate = frameRate, animations = animations, quality = quality, effects = effects)

    fun applyTo(t: TerminalSettings) = t.copy(scrollbackLines = scrollbackLines)

    companion object {
        val DEFAULT = BALANCED

        /** Profil, dessen Werte alle eingestellt sind; null = individuell angepasst. */
        fun matching(d: DesktopSettings, t: TerminalSettings): PerformanceProfile? =
            entries.firstOrNull { it.applyTo(d) == d && it.applyTo(t) == t }
    }
}
