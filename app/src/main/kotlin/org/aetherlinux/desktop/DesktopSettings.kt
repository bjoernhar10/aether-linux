package org.aetherlinux.desktop

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.aetherlinux.engine.desktop.DesktopEffects
import org.aetherlinux.engine.desktop.DesktopOptions
import org.aetherlinux.engine.desktop.DesktopSessionType
import org.aetherlinux.engine.desktop.RenderBackend

/** Wie Fingereingaben auf dem Desktop wirken. */
enum class TouchMode {
    /** Finger = Zeiger: Tippen klickt an der berührten Stelle. */
    DIRECT,
    /** Bildschirm als Trackpad: der Zeiger bewegt sich relativ. */
    TRACKPAD,
}

/** Obergrenze der Desktop-Auflösung (Software-Rendering, ADR-030). */
enum class ResolutionLimit(val maxPixels: Long, val title: String) {
    LOW(1280L * 800L, "Niedrig (bis 1280×800)"),
    MEDIUM(1920L * 1200L, "Mittel (bis 1920×1200)"),
    NATIVE(Long.MAX_VALUE / 4, "Bildschirmauflösung"),
}

/**
 * Bildqualität (ADR-045): Anteil der Fensterauflösung, in dem der Desktop gerendert und übertragen
 * wird, und Glättung beim Hochskalieren. Weniger Pixel sparen Rendern, Bildabgriff und Kopien.
 */
enum class ImageQuality(val title: String, val renderScale: Float, val smooth: Boolean) {
    HIGH("Hoch", 1f, true),
    BALANCED("Ausgewogen (75 %)", 0.75f, true),
    FAST("Schnell (50 %)", 0.5f, false),
}

/**
 * Grafikmodus der Linux-Anwendungen (ADR-044). Experimentelle Backends (Venus/Zink) gibt es
 * nicht: Android stellt die nötigen Schnittstellen ohne Root nicht bereit.
 */
enum class GraphicsMode(val title: String) {
    /** VirGL nur nach bestandenem Selbsttest, der es auch schneller als llvmpipe misst. */
    AUTO("Automatisch"),
    HARDWARE("Hardwarebeschleunigung (VirGL)"),
    SOFTWARE("Software-Rendering (llvmpipe)"),
}

data class DesktopSettings(
    /** Skalierung der Linux-Oberfläche; null = aus der Pixeldichte. */
    val scale: Float? = null,
    val resolution: ResolutionLimit = ResolutionLimit.MEDIUM,
    /** Desktop-Größe folgt dem Fenster (RFB SetDesktopSize). */
    val dynamicResolution: Boolean = true,
    val audio: Boolean = false,
    /** Android-Mikrofon als Linux-Eingang (nur mit Audio und erteilter RECORD_AUDIO-Berechtigung). */
    val microphone: Boolean = false,
    val touchMode: TouchMode = TouchMode.DIRECT,
    val keymap: String = "de",
    /** Höchste Bildrate der VNC-Übertragung (Xvnc `-FrameRate`). */
    val frameRate: Int = 30,
    /** Animationen der KDE-Anwendungen (Software-Rendering: kostet CPU). */
    val animations: Boolean = false,
    val session: DesktopSessionType = DesktopSessionType.PLASMA,
    val graphics: GraphicsMode = GraphicsMode.AUTO,
    /** Letzter Grafik-Selbsttest: VirGL rendert korrekt auf der GPU und schneller als llvmpipe. */
    val gpuValidated: Boolean = false,
    /** Kurzbericht des letzten Selbsttests (null = nie gelaufen). */
    val gpuSelfTest: String? = null,
    /** Feste Desktop-Auflösung (Breite × Höhe); null = folgt dem Fenster. */
    val manualResolution: Pair<Int, Int>? = null,
    val quality: ImageQuality = ImageQuality.HIGH,
    /** Leiste mit Esc, Tab, Strg, Alt, Super, Pfeilen und F-Tasten unter dem Desktop. */
    val specialKeys: Boolean = false,
    /** KWin-Effekte der Plasma-Sitzung (ADR-046). */
    val effects: DesktopEffects = DesktopEffects.REDUCED,
    /** Dateiindizierung (Baloo). */
    val indexing: Boolean = false,
    /** Plasma ohne Dienste, die im Container nichts tun (ADR-046). */
    val slimServices: Boolean = true,
) {
    /** Einstellungen, die beim Start der Sitzung gelten. */
    fun options() = DesktopOptions(
        audio = audio, microphone = microphone, keymap = keymap, frameRate = frameRate, animations = animations, session = session, render = renderBackend,
        effects = effects, indexing = indexing, slimServices = slimServices,
    )

    val renderBackend: RenderBackend
        get() = when (graphics) {
            GraphicsMode.SOFTWARE -> RenderBackend.SOFTWARE
            GraphicsMode.HARDWARE -> RenderBackend.VIRGL
            GraphicsMode.AUTO -> if (gpuValidated) RenderBackend.VIRGL else RenderBackend.SOFTWARE
        }

    companion object {
        val SCALE_CHOICES = listOf(null, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
        val FRAME_RATE_CHOICES = listOf(15, 30, 60)
        val RESOLUTION_CHOICES = listOf(1280 to 800, 1600 to 1000, 1920 to 1200, 2560 to 1600)

        fun parseResolution(text: String?): Pair<Int, Int>? {
            val m = Regex("(\\d{3,4})x(\\d{3,4})").matchEntire(text ?: return null) ?: return null
            val w = m.groupValues[1].toInt()
            val h = m.groupValues[2].toInt()
            return if (w in 320..8192 && h in 240..8192 && w % 2 == 0 && h % 2 == 0) w to h else null
        }
    }
}

/** Dauerhafte Ablage der Desktop-Einstellungen (SharedPreferences, nur lokal). */
class DesktopSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("desktop", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<DesktopSettings> = _settings.asStateFlow()

    fun update(transform: (DesktopSettings) -> DesktopSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit()
            .putFloat("scale", next.scale ?: 0f)
            .putString("resolution", next.resolution.name)
            .putBoolean("dynamicResolution", next.dynamicResolution)
            .putBoolean("audio", next.audio)
            .putBoolean("microphone", next.microphone)
            .putString("touchMode", next.touchMode.name)
            .putString("keymap", next.keymap)
            .putInt("frameRate", next.frameRate)
            .putBoolean("animations", next.animations)
            .putString("session", next.session.name)
            .putString("graphics", next.graphics.name)
            .putBoolean("gpuValidated", next.gpuValidated)
            .putString("gpuSelfTest", next.gpuSelfTest)
            .putString("manualResolution", next.manualResolution?.let { "${it.first}x${it.second}" })
            .putString("quality", next.quality.name)
            .putBoolean("specialKeys", next.specialKeys)
            .putString("effects", next.effects.name)
            .putBoolean("indexing", next.indexing)
            .putBoolean("slimServices", next.slimServices)
            .apply()
    }

    private fun load(): DesktopSettings {
        val d = DesktopSettings()
        return DesktopSettings(
            scale = prefs.getFloat("scale", 0f).takeIf { it > 0f },
            resolution = enumOr(prefs.getString("resolution", null), d.resolution),
            dynamicResolution = prefs.getBoolean("dynamicResolution", d.dynamicResolution),
            audio = prefs.getBoolean("audio", d.audio),
            microphone = prefs.getBoolean("microphone", d.microphone),
            touchMode = enumOr(prefs.getString("touchMode", null), d.touchMode),
            keymap = prefs.getString("keymap", null) ?: d.keymap,
            frameRate = prefs.getInt("frameRate", d.frameRate)
                .coerceIn(org.aetherlinux.engine.desktop.DesktopOptions.MIN_FRAME_RATE, org.aetherlinux.engine.desktop.DesktopOptions.MAX_FRAME_RATE),
            animations = prefs.getBoolean("animations", d.animations),
            session = enumOr(prefs.getString("session", null), d.session),
            graphics = enumOr(prefs.getString("graphics", null), d.graphics),
            gpuValidated = prefs.getBoolean("gpuValidated", d.gpuValidated),
            gpuSelfTest = prefs.getString("gpuSelfTest", null),
            manualResolution = DesktopSettings.parseResolution(prefs.getString("manualResolution", null)),
            quality = enumOr(prefs.getString("quality", null), d.quality),
            specialKeys = prefs.getBoolean("specialKeys", d.specialKeys),
            effects = enumOr(prefs.getString("effects", null), d.effects),
            indexing = prefs.getBoolean("indexing", d.indexing),
            slimServices = prefs.getBoolean("slimServices", d.slimServices),
        )
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default
}
