package com.harmony.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Harmony's desktop colours, in a dark and a light version, as designed in
 * Figma ("Harmony Desktop · Light / Dark").
 */
class HarmonyColors(
    val dark: Boolean,
    /** The page behind the cards. */
    val background: Color,
    val sidebar: Color,
    /** Cards, song rows and the transport bar. */
    val surface: Color,
    val ink: Color,
    val muted: Color,
    /** Dividers and the volume track. */
    val line: Color,
    val accent: Color,
    /** The tonal button's fill ("Queue", "Your mix"). */
    val accentSoft: Color,
    /** The featured record card and the linked phone's card. */
    val featured: Color,
    val featuredEyebrow: Color,
    val featuredMuted: Color,
    /** The primary button: dark on light, light on dark. */
    val primary: Color,
    val onPrimary: Color,
    /** The chosen sidebar item's fill. */
    val selectedNav: Color,
    /** The title bar, left to right. */
    val titleBar: List<Color>,
    val captionFill: Color,
    val captionBorder: Color,
    val captionClose: Color,
    val searchFill: Color,
    val searchBorder: Color,
    val searchText: Color,
    /** The waveform's bars still to play. */
    val waveRest: Color,
    /** The transport's outlined buttons. */
    val buttonFill: Color,
    val buttonStroke: Color,
    /** Kept for the parts still drawn the old way. */
    val surfaceHigh: Color,
    val chip: Color,
    val neu: Color,
    val neuLight: Color,
    val neuDark: Color,
    val panel: Color,
)

object Accent {
    val Purple = Color(0xFF5956C2)
    val PurpleDeep = Color(0xFF433FA8)
    val PurpleLight = Color(0xFFA19DEA)
    val Orange = Color(0xFFF2A65A)
    val Cyan = Color(0xFF35E0FF)
    val Pink = Color(0xFFE0517E)
    val Green = Color(0xFF3CB45A)
    val Amber = Color(0xFFE0A030)

    /** The progress wave, from the start of the song to where it is. */
    val Wave = listOf(
        Color(0xFF8F5CFF), Color(0xFFE48AB3), Color(0xFFF3A45E), Color(0xFFE9C85A),
        Color(0xFF63C99B), Color(0xFF39B9D3), Color(0xFF6C63FF),
    )

    /** The rim around records and cards. */
    val Rim = listOf(Color(0xFF8F5CFF), Color(0xFF39B9D3), Color(0xFFF3A45E), Color(0xFFE48AB3), Color(0xFF8F5CFF))
}

val LightColors = HarmonyColors(
    dark = false,
    background = Color(0xFFF2F2EE),
    sidebar = Color(0xFFEAEAE5),
    surface = Color(0xFFFAFAF7),
    ink = Color(0xFF191A1D),
    muted = Color(0xFF57575E),
    line = Color(0xFFD4D4CD),
    accent = Color(0xFF5956C2),
    accentSoft = Color(0xFFE4E2F6),
    featured = Color(0xFFC6C3F2),
    featuredEyebrow = Color(0xFF312D56),
    featuredMuted = Color(0xFF37344E),
    primary = Color(0xFF191A1D),
    onPrimary = Color(0xFFFAFAF7),
    selectedNav = Color(0x17524DC4),
    titleBar = listOf(Color(0xFFEAEAE5), Color(0xFFF5F4F6), Color(0xFFE8E5F4)),
    captionFill = Color(0xFFF7F5FC),
    captionBorder = Color(0xFFD8D2E8),
    captionClose = Color(0xFFE4DFF1),
    searchFill = Color(0xFFFAFAF7),
    searchBorder = Color(0xFFD8D2E8),
    searchText = Color(0xFF57575E),
    waveRest = Color(0xFFCBCAD6),
    buttonFill = Color(0xFFFAFAF7),
    buttonStroke = Color(0xFFD4D4CD),
    surfaceHigh = Color(0xFFF2F2EE),
    chip = Color(0xFFE4E2F6),
    neu = Color(0xFFF2F2EE),
    neuLight = Color(0xFFFFFFFF),
    neuDark = Color(0xFFD4D4CD),
    panel = Color(0xFF191A1D),
)

val DarkColors = HarmonyColors(
    dark = true,
    background = Color(0xFF18181C),
    sidebar = Color(0xFF1B1B20),
    surface = Color(0xFF212126),
    ink = Color(0xFFF4F3F7),
    muted = Color(0xFFB4B1BE),
    line = Color(0xFF393942),
    accent = Color(0xFFA19DEA),
    accentSoft = Color(0xFF302E46),
    featured = Color(0xFFC1BDF2),
    featuredEyebrow = Color(0xFF312D56),
    featuredMuted = Color(0xFF37344E),
    primary = Color(0xFFF4F3F7),
    onPrimary = Color(0xFF212126),
    selectedNav = Color(0x17A8A3F7),
    titleBar = listOf(Color(0xFF1B1B20), Color(0xFF23232A), Color(0xFF2B283B)),
    captionFill = Color(0xFF22212B),
    captionBorder = Color(0xFF4C465B),
    captionClose = Color(0xFF3B334D),
    searchFill = Color(0xFF18181C),
    searchBorder = Color(0xFF4C465B),
    searchText = Color(0xFFC9C6D4),
    waveRest = Color(0xFF4A4955),
    buttonFill = Color(0xFF212126),
    buttonStroke = Color(0xFF393942),
    surfaceHigh = Color(0xFF2A2A30),
    chip = Color(0xFF302E46),
    neu = Color(0xFF212126),
    neuLight = Color(0xFF2A2A30),
    neuDark = Color(0xFF101013),
    panel = Color(0xFF212126),
)

val LocalHarmonyColors = staticCompositionLocalOf { DarkColors }

/** Inter: the desktop design's typeface (bundled, OFL). */
val Inter = FontFamily(
    Font("fonts/inter_regular.ttf", FontWeight.Normal),
    Font("fonts/inter_medium.ttf", FontWeight.Medium),
    Font("fonts/inter_semibold.ttf", FontWeight.SemiBold),
    Font("fonts/inter_bold.ttf", FontWeight.Bold),
    Font("fonts/inter_bold.ttf", FontWeight.ExtraBold),
)

/** IBM Plex Mono: the small uppercase labels ("YOUR LIBRARY", "OUTPUT"). */
val PlexMono = FontFamily(Font("fonts/ibm_plex_mono_medium.ttf", FontWeight.Medium))

/** Bitcount Grid Single: the dot-matrix digits (elapsed time, pairing code). */
val Bitcount = FontFamily(Font("fonts/bitcount_grid_single_semibold.ttf", FontWeight.SemiBold))

/** Figtree: kept for anything that asks for it by name. */
val Figtree = FontFamily(
    Font("fonts/Figtree-Regular.ttf", FontWeight.Normal),
    Font("fonts/Figtree-Medium.ttf", FontWeight.Medium),
    Font("fonts/Figtree-SemiBold.ttf", FontWeight.SemiBold),
    Font("fonts/Figtree-Bold.ttf", FontWeight.Bold),
    Font("fonts/Figtree-ExtraBold.ttf", FontWeight.ExtraBold),
)

/** Every text style in Inter, without Material's extra letter spacing. */
private val HarmonyTypography: Typography = Typography().let { t ->
    fun TextStyle.h() = copy(fontFamily = Inter, letterSpacing = 0.sp)
    Typography(
        displayLarge = t.displayLarge.h(), displayMedium = t.displayMedium.h(), displaySmall = t.displaySmall.h(),
        headlineLarge = t.headlineLarge.h(), headlineMedium = t.headlineMedium.h(), headlineSmall = t.headlineSmall.h(),
        titleLarge = t.titleLarge.h(), titleMedium = t.titleMedium.h(), titleSmall = t.titleSmall.h(),
        bodyLarge = t.bodyLarge.h().copy(fontSize = 14.sp, lineHeight = 1.4.em),
        bodyMedium = t.bodyMedium.h(), bodySmall = t.bodySmall.h(),
        labelLarge = t.labelLarge.h(), labelMedium = t.labelMedium.h(), labelSmall = t.labelSmall.h(),
    )
}

@Composable
fun HarmonyTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) DarkColors else LightColors
    val scheme = if (dark) {
        darkColorScheme(primary = colors.accent, background = colors.background, surface = colors.surface, onSurface = colors.ink, onBackground = colors.ink)
    } else {
        lightColorScheme(primary = colors.accent, background = colors.background, surface = colors.surface, onSurface = colors.ink, onBackground = colors.ink)
    }
    CompositionLocalProvider(LocalHarmonyColors provides colors) {
        MaterialTheme(colorScheme = scheme, typography = HarmonyTypography, content = content)
    }
}

/** "3:07", "1:02:45". */
fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
