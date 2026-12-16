package org.aetherlinux.engine.terminal

import android.content.Context
import android.content.res.Configuration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Schrift des Terminals (ADR-029). */
enum class TerminalFont {
    /** Mitgelieferte JetBrains Mono Nerd Font Mono (OFL-1.1) – inkl. Powerline-/Nerd-Symbolen. */
    NERD_FONT,
    /** Monospace-Schrift des Systems. */
    SYSTEM_MONOSPACE,
    /** Vom Benutzer importierte TTF/OTF-Datei (z. B. eine andere Nerd Font). */
    CUSTOM,
}

/** Wann die Sondertastenleiste (Strg, Alt, Esc, Tab, Pfeile …) erscheint. */
enum class ExtraKeysMode { AUTO, ALWAYS, NEVER }

data class TerminalSettings(
    val fontSizeSp: Int = DEFAULT_FONT_SIZE_SP,
    val font: TerminalFont = TerminalFont.NERD_FONT,
    val scrollbackLines: Int = DEFAULT_SCROLLBACK,
    val extraKeys: ExtraKeysMode = ExtraKeysMode.AUTO,
) {
    fun withFontSize(sp: Int) = copy(fontSizeSp = sp.coerceIn(MIN_FONT_SIZE_SP, MAX_FONT_SIZE_SP))

    /** Sondertastenleiste nur ohne Hardware-Tastatur (AUTO) bzw. nach Einstellung. */
    fun showExtraKeys(hardwareKeyboard: Boolean) = when (extraKeys) {
        ExtraKeysMode.AUTO -> !hardwareKeyboard
        ExtraKeysMode.ALWAYS -> true
        ExtraKeysMode.NEVER -> false
    }

    companion object {
        const val DEFAULT_FONT_SIZE_SP = 14
        const val MIN_FONT_SIZE_SP = 6
        const val MAX_FONT_SIZE_SP = 40
        const val DEFAULT_SCROLLBACK = 5_000
        /** Obergrenze der Termux-Engine für das Transkript. */
        const val MAX_SCROLLBACK = 50_000
        val SCROLLBACK_CHOICES = listOf(1_000, 5_000, 10_000, 20_000, MAX_SCROLLBACK)
    }
}

/** Dauerhafte Ablage der Terminal-Einstellungen (SharedPreferences, nur lokal). */
class TerminalSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("terminal", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<TerminalSettings> = _settings.asStateFlow()

    /** Ablageort einer importierten Schrift. */
    val customFontFile = java.io.File(context.filesDir, "terminal/custom-font.ttf")

    fun update(transform: (TerminalSettings) -> TerminalSettings) {
        val next = transform(_settings.value).let { it.withFontSize(it.fontSizeSp) }
            .let { it.copy(scrollbackLines = it.scrollbackLines.coerceIn(100, TerminalSettings.MAX_SCROLLBACK)) }
        _settings.value = next
        prefs.edit()
            .putInt("fontSizeSp", next.fontSizeSp)
            .putString("font", next.font.name)
            .putInt("scrollbackLines", next.scrollbackLines)
            .putString("extraKeys", next.extraKeys.name)
            .apply()
    }

    private fun load(): TerminalSettings {
        val d = TerminalSettings()
        return TerminalSettings(
            fontSizeSp = prefs.getInt("fontSizeSp", d.fontSizeSp),
            font = enumOrDefault(prefs.getString("font", null), d.font),
            scrollbackLines = prefs.getInt("scrollbackLines", d.scrollbackLines),
            extraKeys = enumOrDefault(prefs.getString("extraKeys", null), d.extraKeys),
        ).withFontSize(prefs.getInt("fontSizeSp", d.fontSizeSp))
    }

    private inline fun <reified E : Enum<E>> enumOrDefault(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default
}

object HardwareKeyboard {
    /**
     * `true`, wenn eine physische Tastatur angeschlossen und aktiv ist. Dann
     * blendet das Terminal weder die Bildschirmtastatur noch die
     * Sondertastenleiste von selbst ein (ADR-028).
     */
    fun isConnected(configuration: Configuration): Boolean =
        configuration.keyboard != Configuration.KEYBOARD_NOKEYS &&
            configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
}
