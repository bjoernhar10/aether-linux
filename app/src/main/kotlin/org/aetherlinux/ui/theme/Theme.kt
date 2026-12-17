package org.aetherlinux.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.aetherlinux.R

/**
 * Monochrome Palette (ADR-036): OLED-Schwarz, Weiß, abgestufte Grautöne.
 * Es gibt bewusst keine Akzentfarbe; Zustände werden über Form, Symbol und
 * Text unterschieden, nie über Farbe allein. Kontraste gegen #000000:
 * [TextPrimary] 21:1, [TextSecondary] 8,3:1, [TextTertiary] 4,7:1 (AA).
 */
object AetherPalette {
    val Black = Color(0xFF000000)
    /** Flächen, gestaffelt; jede Stufe ist auf OLED als eigene Ebene sichtbar. */
    val Surface1 = Color(0xFF0A0A0A)
    val Surface2 = Color(0xFF121212)
    val Surface3 = Color(0xFF1A1A1A)
    val Surface4 = Color(0xFF242424)
    val Hairline = Color(0xFF1F1F1F)
    val Outline = Color(0xFF3D3D3D)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFA6A6A6)
    val TextTertiary = Color(0xFF7A7A7A)
    val Disabled = Color(0xFF5C5C5C)
}

private val Colors = darkColorScheme(
    primary = AetherPalette.TextPrimary,
    onPrimary = AetherPalette.Black,
    primaryContainer = AetherPalette.Surface4,
    onPrimaryContainer = AetherPalette.TextPrimary,
    inversePrimary = AetherPalette.Black,
    secondary = Color(0xFFD6D6D6),
    onSecondary = AetherPalette.Black,
    secondaryContainer = AetherPalette.Surface4,
    onSecondaryContainer = AetherPalette.TextPrimary,
    tertiary = Color(0xFFD6D6D6),
    onTertiary = AetherPalette.Black,
    tertiaryContainer = AetherPalette.Surface4,
    onTertiaryContainer = AetherPalette.TextPrimary,
    background = AetherPalette.Black,
    onBackground = AetherPalette.TextPrimary,
    surface = AetherPalette.Black,
    onSurface = AetherPalette.TextPrimary,
    surfaceVariant = AetherPalette.Surface3,
    onSurfaceVariant = AetherPalette.TextSecondary,
    surfaceTint = Color.Transparent,
    inverseSurface = AetherPalette.TextPrimary,
    inverseOnSurface = AetherPalette.Black,
    // Fehler bleiben monochrom; erkennbar an Symbol, Rahmen und Text.
    error = AetherPalette.TextPrimary,
    onError = AetherPalette.Black,
    errorContainer = AetherPalette.Surface4,
    onErrorContainer = AetherPalette.TextPrimary,
    outline = AetherPalette.Outline,
    outlineVariant = AetherPalette.Hairline,
    scrim = AetherPalette.Black,
    surfaceBright = AetherPalette.Surface4,
    surfaceDim = AetherPalette.Black,
    surfaceContainerLowest = AetherPalette.Black,
    surfaceContainerLow = AetherPalette.Surface1,
    surfaceContainer = AetherPalette.Surface2,
    surfaceContainerHigh = AetherPalette.Surface3,
    surfaceContainerHighest = AetherPalette.Surface4,
)

/** JetBrains Mono (mitgeliefert für das Terminal) für Pfade, IDs und Messwerte. */
val MonoFamily = FontFamily(Font(R.font.jetbrains_mono_nerd_font_mono))

private val Base = Typography()

private val AetherTypography = Typography(
    displaySmall = Base.displaySmall.copy(fontWeight = FontWeight.Light, letterSpacing = (-0.5).sp),
    headlineLarge = Base.headlineLarge.copy(fontWeight = FontWeight.Normal, letterSpacing = (-0.5).sp),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.Normal, letterSpacing = (-0.25).sp),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.Normal),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.Medium),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.Medium),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.Medium),
    bodyLarge = Base.bodyLarge,
    bodyMedium = Base.bodyMedium,
    bodySmall = Base.bodySmall,
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.Medium),
    labelMedium = Base.labelMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp),
    labelSmall = Base.labelSmall.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp),
)

/** Zusätzliche Textstile, die Material 3 nicht kennt. */
object AetherText {
    /** Kleine Überschrift über Abschnitten („SPEICHER“). */
    val Overline = TextStyle(fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.2.sp)
    /** Technische Werte (Pfade, Größen, PIDs). */
    val Mono = TextStyle(fontFamily = MonoFamily, fontSize = 13.sp, lineHeight = 18.sp)
    val MonoSmall = TextStyle(fontFamily = MonoFamily, fontSize = 12.sp, lineHeight = 16.sp)
    /** Große Kennzahl in Kacheln. */
    val Metric = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.5).sp)
}

private val AetherShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Abstandsraster (4-dp-Basis); alle Layouts verwenden nur diese Werte. */
object Spacing {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val xxxl = 48.dp
    /** Maximale Lesebreite für Inhaltsspalten auf sehr breiten Displays. */
    val contentMaxWidth = 1280.dp
}

/**
 * Immer dunkel: Das Designsystem ist für OLED-Schwarz ausgelegt und nutzt
 * bewusst keine dynamischen Farben (ADR-036).
 */
@Composable
fun AetherTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, typography = AetherTypography, shapes = AetherShapes) {
        // Text außerhalb einer Surface (z. B. in Panels) ist sonst schwarz.
        CompositionLocalProvider(LocalContentColor provides AetherPalette.TextPrimary, content = content)
    }
}

/** Für Vorschauen und UI-Tests: Theme auf schwarzer Fläche. */
@Composable
fun AetherPreview(content: @Composable () -> Unit) = AetherTheme {
    Surface(color = AetherPalette.Black, contentColor = AetherPalette.TextPrimary, content = content)
}
