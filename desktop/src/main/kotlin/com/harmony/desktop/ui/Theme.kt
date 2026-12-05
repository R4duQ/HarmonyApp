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
 * Harmony's desktop colours (Figma "Harmony Desktop · Rich · Light / Dark").
 * The first block is the Rich palette every screen is drawn with; the rest
 * are older names kept pointing at the same values.
 */
class HarmonyColors(
    val dark: Boolean,
    /** The page behind the cards. */
    val background: Color,
    val sidebar: Color,
    /** Cards, rows and the player. */
    val surface: Color,
    val ink: Color,
    /** Secondary text ("ink 2"). */
    val muted: Color,
    /** The IBM Plex Mono labels and times. */
    val mono: Color,
    /** Dividers and outlines. */
    val line: Color,
    /** Accent text and icons: links, the artist's name, a heart that's on. */
    val accent: Color,
    /** The accent as a fill: the primary button, the selected chip, the played wave. */
    val accentFill: Color,
    /** The quieter blue-violet (charts, the second accent). */
    val accent2: Color,
    /** The soft fill under chips, soft buttons and tracks of sliders. */
    val soft: Color,
    /** A selected row, the signal path pill, the playing song. */
    val selected: Color,
    /** The sidebar's chosen item and its mark. */
    val navSelected: Color,
    val navMark: Color,
    /** The waveform's bars still to play. */
    val waveRest: Color,
    /** The play button and tooltips: ink as a fill, and what sits on it. */
    val inkFill: Color,
    val onInkFill: Color,
    /** Shadows, as drawn: a violet black in the light theme, black in the dark one. */
    val shadow: Color,
    val shadowScale: Float,
    /** The title bar, left to right. */
    val titleBar: List<Color>,
    /** The profile button's circle. */
    val profile: Color,
    /** The page header's wash, top to bottom. */
    val headerWash: Color,
    /** Signal quality: lossless, enhanced (and its pill), high, low, clipping. */
    val lossless: Color,
    val enhanced: Color,
    val enhancedSoft: Color,
    val high: Color,
    val low: Color,
    val clip: Color,
    // Older names, the same colours.
    val accentSoft: Color = selected,
    val primary: Color = accentFill,
    val onPrimary: Color = Color.White,
    val selectedNav: Color = navSelected,
    val captionFill: Color = surface,
    val captionBorder: Color = line,
    val captionClose: Color = selected,
    val searchFill: Color = background,
    val searchBorder: Color = line,
    val searchText: Color = muted,
    val buttonFill: Color = surface,
    val buttonStroke: Color = line,
    val surfaceHigh: Color = soft,
    val chip: Color = soft,
    val featured: Color = selected,
    val featuredEyebrow: Color = accent,
    val featuredMuted: Color = muted,
    val neu: Color = surface,
    val neuLight: Color = surface,
    val neuDark: Color = line,
    val panel: Color = surface,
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
    background = Color(0xFFF6F5F3),
    sidebar = Color(0xFFEFEEEC),
    surface = Color(0xFFFFFEFD),
    ink = Color(0xFF212329),
    muted = Color(0xFF5C606B),
    mono = Color(0xFF646773),
    line = Color(0xFFDCDDE2),
    accent = Color(0xFF613B97),
    accentFill = Color(0xFF613B97),
    accent2 = Color(0xFF5956C2),
    soft = Color(0xFFEAE8F0),
    selected = Color(0xFFEFE7F7),
    navSelected = Color(0x299678BC),
    navMark = Color(0xFF5E4089),
    waveRest = Color(0xFFD9D4E4),
    inkFill = Color(0xFF212329),
    onInkFill = Color(0xFFFFFFFF),
    shadow = Color(0xFF211A33),
    shadowScale = 1f,
    titleBar = listOf(Color(0xFFEFEEEC), Color(0xFFFFFEFD), Color(0xFFECE5F2)),
    profile = Color(0xFFD8C9EE),
    headerWash = Color(0xFFECE6F2),
    lossless = Color(0xFF7A3FD1),
    enhanced = Color(0xFF2F6FD1),
    enhancedSoft = Color(0xFFE3ECFA),
    high = Color(0xFF2F8F5B),
    low = Color(0xFFC98A1B),
    clip = Color(0xFFC8423B),
)

val DarkColors = HarmonyColors(
    dark = true,
    background = Color(0xFF18181C),
    sidebar = Color(0xFF1B1B20),
    surface = Color(0xFF212126),
    ink = Color(0xFFF4F3F7),
    muted = Color(0xFFB4B1BE),
    mono = Color(0xFF9D9AA8),
    line = Color(0xFF393942),
    accent = Color(0xFFC2A6F0),
    accentFill = Color(0xFF8F68D0),
    accent2 = Color(0xFFA19DEA),
    soft = Color(0xFF2A2A30),
    selected = Color(0xFF33294A),
    navSelected = Color(0x29B6A1D0),
    navMark = Color(0xFFB393EA),
    waveRest = Color(0xFF4A4955),
    inkFill = Color(0xFFF4F3F7),
    onInkFill = Color(0xFF18181C),
    shadow = Color(0xFF000000),
    shadowScale = 1.8f,
    titleBar = listOf(Color(0xFF1B1B20), Color(0xFF212126), Color(0xFF2C2737)),
    profile = Color(0xFF4A3D66),
    headerWash = Color(0xFF2C2737),
    lossless = Color(0xFFA274F5),
    enhanced = Color(0xFF6A9CF0),
    enhancedSoft = Color(0xFF1F2B40),
    high = Color(0xFF4CBB80),
    low = Color(0xFFE0A64A),
    clip = Color(0xFFEC6A62),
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

/** Instrument Sans: the Rich design's headings ("Good evening", "Recently played"). */
val InstrumentSans = FontFamily(
    Font("fonts/instrument_sans_medium.ttf", FontWeight.Medium),
    Font("fonts/instrument_sans_semibold.ttf", FontWeight.SemiBold),
    Font("fonts/instrument_sans_semibold.ttf", FontWeight.Bold),
)

/** Instrument Serif: album and song titles on their own pages. */
val InstrumentSerif = FontFamily(Font("fonts/instrument_serif_regular.ttf", FontWeight.Normal))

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
