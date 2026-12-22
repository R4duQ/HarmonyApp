package com.harmony.app.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.harmony.core.ui.theme.Room
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * The liquid glass navigation bar from Figma (file Bj9Z7C1JD7kaXGK8h5Tw8M,
 * "Navbar · Liquid glass reference" 8:2 and its animated twin 8:4): charcoal
 * glass with a mint rim and two soft reflections, the selected tab carried in
 * a glass pill in a notch cut into the bar's top edge, its icon raised over
 * its name, and the 5.4 s timeline's tab changes, step for step.
 */

/**
 * One stroke of a tab's glyph, in Figma's 22 dp icon box: its path, stroke,
 * and the layer's box (its centre is where its landing wobble turns).
 */
class GlassStroke internal constructor(
    internal val path: String,
    internal val width: Float,
    internal val cap: StrokeCap,
    internal val join: StrokeJoin,
    internal val box: Rect,
)

/** A tab's glyph: Figma's vectors, and how each settles when its tab is chosen ([Settle]). */
enum class GlassGlyph(internal val strokes: List<GlassStroke>) {
    Listen(
        listOf(
            GlassStroke(
                "M2.75 12.2V11.1C2.75 6.53998 6.44 2.84998 11 2.84998C15.56 2.84998 19.25 6.53998 19.25 11.1V12.2" +
                    "M2.75 12.2H4.85C5.97 12.2 6.7 13.02 6.7 14.1V17.55C6.7 18.43 6 19.15 5.1 19.15H4.45C3.51 19.15 2.75 18.39 2.75 17.45V12.2Z" +
                    "M19.25 12.2H17.15C16.03 12.2 15.3 13.02 15.3 14.1V17.55C15.3 18.43 16 19.15 16.9 19.15H17.55C18.49 19.15 19.25 18.39 19.25 17.45V12.2Z",
                1.85f, StrokeCap.Round, StrokeJoin.Miter, Rect(2.75f, 2.85f, 19.25f, 19.15f),
            ),
        ),
    ),
    Online(
        listOf(
            GlassStroke(
                "M11 2.75C15.56 2.75 19.25 6.44 19.25 11C19.25 15.56 15.56 19.25 11 19.25C6.44 19.25 2.75 15.56 2.75 11C2.75 6.44 6.44 2.75 11 2.75Z" +
                    "M2.95 11H19.05" +
                    "M11 2.75C13.2 5 14.35 7.85 14.35 11C14.35 14.15 13.2 17 11 19.25C8.8 17 7.65 14.15 7.65 11C7.65 7.85 8.8 5 11 2.75Z",
                1.7f, StrokeCap.Butt, StrokeJoin.Round, Rect(2.75f, 2.75f, 19.25f, 19.25f),
            ),
        ),
    ),
    Library(
        listOf(
            // The rear card, then the front one with its note.
            GlassStroke("M2.54999 6.79999V17.05C2.54999 18.43 3.66999 19.55 5.04999 19.55H14.9", 1.7f, StrokeCap.Butt, StrokeJoin.Miter, Rect(2.55f, 6.8f, 14.9f, 19.55f)),
            GlassStroke(
                "M13.5 12.35V6.95001L16.1 6.15001M13.5 12.35C13.5 13.16 12.72 13.7 11.75 13.7C10.81 13.7 10.15 13.19 10.15 12.5" +
                    "C10.15 11.75 10.86 11.2 11.86 11.2C12.8 11.2 13.5 11.67 13.5 12.35Z" +
                    "M8.30001 2.45001H17.1C18.4 2.45001 19.45 3.50001 19.45 4.80001V14.3C19.45 15.6 18.4 16.65 17.1 16.65H8.30001" +
                    "C7.00001 16.65 5.95001 15.6 5.95001 14.3V4.80001C5.95001 3.50001 7.00001 2.45001 8.30001 2.45001Z",
                1.7f, StrokeCap.Butt, StrokeJoin.Miter, Rect(5.95f, 2.45f, 19.45f, 16.65f),
            ),
        ),
    ),
    Add(listOf(GlassStroke("M11 3.54999V18.45M3.54999 11H18.45", 2.04f, StrokeCap.Butt, StrokeJoin.Round, Rect(3.55f, 3.55f, 18.45f, 18.45f)))),
}

/** A destination in the glass bar. */
data class GlassTab(val label: String, val glyph: GlassGlyph)

/** The reference's numbers, in dp, at its 393 dp width. */
private object Glass {
    /** 110 in the frame, of which the gesture inset is 24 (the handle sits 12 above its foot). */
    const val BAR_H = 86f
    const val FIRST_CENTRE = 73f // the first tab's centre: 21 + 104 / 2
    const val LAST_FROM_RIGHT = 72f // the last tab's centre from the right edge: 20 + 104 / 2
    const val PILL_W = 92f
    const val PILL_H = 44f
    const val ICON = 22f
    const val ICON_TOP = 11f // a tab's icon at rest (the tab sits 2 above the bar, the icon 13 into it)
    const val LIFT = 7f // the selected one rises this far, its name under it
    const val LABEL_TOP = 28f
    const val CORNER = 27f
    val Rest = Color(0xFFA4AFA3)
    val Mint = Color(0xFF99E1BC)
    val Backdrop = arrayOf(0f to Color(0xFF253028), 0.34f to Color(0xFF181D19), 0.68f to Color(0xFF202922), 1f to Color(0xFF2A382F))
    val Shade = arrayOf(0f to Color(17, 20, 17).copy(alpha = 0f), 0.46f to Color(17, 20, 17).copy(alpha = 0.1f), 1f to Color(12, 14, 12).copy(alpha = 0.73f))
    val Surface = arrayOf(
        0f to Color(182, 233, 207).copy(alpha = 0.083f), 0.25f to Color(153, 225, 188).copy(alpha = 0.022f),
        0.7f to Color(29, 36, 30).copy(alpha = 0.044f), 1f to Color(12, 14, 12).copy(alpha = 0.28f),
    )
    /** The bar's 0.9 rim, top to bottom. */
    val SurfaceRim = arrayOf(
        0f to Color(0xFFB6E9CF).copy(alpha = 0.4f), 0.18f to Color(0xFF99E1BC).copy(alpha = 0.19f), 0.55f to Color(0xFFA4AFA3).copy(alpha = 0.1f),
        0.83f to Color(0xFF99E1BC).copy(alpha = 0.17f), 1f to Color(0xFFB6E9CF).copy(alpha = 0.28f),
    )
    val Edge = arrayOf(
        0f to Color(0xFFB6E9CF).copy(alpha = 0.48f), 0.26f to Color(0xFF99E1BC).copy(alpha = 0.2f),
        0.62f to Color(0xFFB6E9CF).copy(alpha = 0.15f), 1f to Color(0xFFB6E9CF).copy(alpha = 0.47f),
    )
    val LightGlaze = arrayOf(0f to Color(182, 233, 207).copy(alpha = 0.16f), 0.43f to Color(153, 225, 188).copy(alpha = 0.045f), 1f to Color(12, 14, 12).copy(alpha = 0.32f))
    val LightBody = arrayOf(0.066667f to Color(0xFF384E41), 0.43333f to Color(0xFF2D3D33), 0.71667f to Color(0xFF253028), 0.9f to Color(0xFF0C0E0C))
    val PillFill = arrayOf(
        0f to Color(182, 233, 207).copy(alpha = 0.14f), 0.32f to Color(153, 225, 188).copy(alpha = 0.044f),
        0.73f to Color(29, 36, 30).copy(alpha = 0.065f), 1f to Color(12, 14, 12).copy(alpha = 0.19f),
    )
    /** The pill's 1 dp rim, top to bottom. */
    val PillRim = arrayOf(
        0f to Color(0xFFB6E9CF).copy(alpha = 0.7f), 0.22f to Color(0xFF99E1BC).copy(alpha = 0.38f), 0.57f to Color(0xFFA4AFA3).copy(alpha = 0.14f),
        0.82f to Color(0xFF99E1BC).copy(alpha = 0.22f), 1f to Color(0xFFB6E9CF).copy(alpha = 0.37f),
    )
}

/** CSS's ease-in-out and ease-out, as the timeline uses them. */
private val EaseInOut: Easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
private val EaseOut: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)

/**
 * One tab change as the 8:4 timeline times it, from the tap: the carrier
 * slides for [duration]; the pill stretches to 1.03 by [peak] and comes back;
 * the old tab's icon drops and its name fades by [leave]; the new one's rises
 * and its name shows from [arrive] to the end.
 */
private class Hop(val duration: Float, val peak: Float, val leave: Float, val arrive: Float)

/** Figma's three changes: Listen → Library, Library → Add, Add → Listen (the same either way). */
private fun hopBetween(a: Int, b: Int): Hop = when (setOf(a, b)) {
    setOf(0, 1) -> Hop(450f, 189f, 94.5f, 346.5f)
    setOf(1, 2) -> Hop(470f, 197.4f, 98.7f, 361.9f)
    else -> if (abs(a - b) == 1) Hop(450f, 189f, 94.5f, 346.5f) else Hop(590f, 247.8f, 94.4f, 489.7f)
}

/**
 * A property's keys after a tab lands, in ms from the landing: the first
 * segment eases out, the rest ease in and out, as the timeline has them.
 */
private class Keys(val times: FloatArray, val values: FloatArray, val rest: Float) {
    fun at(t: Float): Float {
        if (t <= 0f) return rest
        var from = 0f
        var a = rest
        for (i in times.indices) {
            if (t < times[i]) {
                val f = (t - from) / (times[i] - from)
                return a + (values[i] - a) * (if (i == 0) EaseOut else EaseInOut).transform(f)
            }
            from = times[i]
            a = values[i]
        }
        return values.last()
    }
}

/** How one stroke settles when its tab is chosen: turn (rad), scale and shift, about its box's centre. */
private class Settle(
    val rotate: Keys? = null,
    val scaleX: Keys? = null,
    val scaleY: Keys? = null,
    val shiftX: Keys? = null,
    val shiftY: Keys? = null,
)

private fun keys(times: FloatArray, vararg values: Float, rest: Float = 0f) = Keys(times, values, rest)

/** The 8:4 timeline's landings (Library at 22.037 %, Add at 48.148 %, Listen at 81.667 % of 5.4 s), per stroke. */
private fun buildSettle(glyph: GlassGlyph): List<Settle> = when (glyph) {
    // The cards knock against each other and settle.
    GlassGlyph.Library -> {
        val rear = floatArrayOf(160f, 300f, 440f)
        val front = floatArrayOf(140f, 285f, 430f)
        listOf(
            Settle(rotate = keys(rear, -0.095993f, 0.029671f, 0f), shiftX = keys(rear, -1.5f, 0.22f, 0f), shiftY = keys(rear, 0.85f, -0.26f, 0f)),
            Settle(rotate = keys(front, 0.139626f, -0.040143f, 0f), shiftX = keys(front, 0.95f, -0.3f, 0f), shiftY = keys(front, -2.15f, 0.55f, 0f)),
        )
    }
    // The plus swells and turns a quarter, overshooting; turned, it is the same plus.
    GlassGlyph.Add -> {
        val scale = keys(floatArrayOf(135f, 290f, 420f), 1.17f, 0.97f, 1f, rest = 1f)
        listOf(Settle(rotate = keys(floatArrayOf(150f, 270f, 400f), 1.082104f, 1.692969f, 1.570796f), scaleX = scale, scaleY = scale))
    }
    // The globe turns on its axis and bobs.
    GlassGlyph.Online -> {
        val t = floatArrayOf(160f, 310f, 450f)
        listOf(Settle(scaleX = keys(t, 0.74f, 1.06f, 1f, rest = 1f), shiftY = keys(t, -1.3f, 0.35f, 0f)))
    }
    // The headphones tip, narrow and bob.
    GlassGlyph.Listen -> {
        val t = floatArrayOf(190f, 340f, 530f)
        listOf(Settle(rotate = keys(t, 0.139626f, -0.06545f, 0f), scaleX = keys(t, 0.91f, 0.96f, 1f, rest = 1f), shiftY = keys(t, -1.3f, 0.35f, 0f)))
    }
}

private val Settles: Map<GlassGlyph, List<Settle>> = GlassGlyph.entries.associateWith(::buildSettle)

/** The longest landing, after which the bar is still. */
private const val SETTLE_MS = 540f

/** Where everything is at one instant: the carrier's slot, the pill's stretch, and how selected each tab looks. */
private class GlassPose(val carrier: Float, val stretch: Float, val lift: FloatArray)

private class MutableGlassPose(var carrier: Float, var stretch: Float, val lift: FloatArray)

@Stable
private class GlassLayout(val width: Float, val count: Int, val isRtl: Boolean) {
    private val step = if (count > 1) (width - Glass.FIRST_CENTRE - Glass.LAST_FROM_RIGHT) / (count - 1) else 0f
    fun centre(slot: Float): Float {
        val ltr = Glass.FIRST_CENTRE + step * slot
        return if (isRtl) width - ltr else ltr
    }
    fun slotAt(xDp: Float): Float {
        if (count <= 1 || step <= 0f) return 0f
        val ltrX = if (isRtl) width - xDp else xDp
        return ((ltrX - Glass.FIRST_CENTRE) / step).coerceIn(0f, (count - 1).toFloat())
    }
    fun rest(selected: Int) = GlassPose(selected.toFloat(), 1f, FloatArray(count) { if (it == selected) 1f else 0f })
}

internal enum class SystemNavMode { BUTTONS, GESTURE_PILL, FULLSCREEN_SWIPE }

internal data class AdaptiveNavBarMetrics(
    val mode: SystemNavMode,
    val barHeight: Dp,
    val bottomInset: Dp,
)

internal fun resolveAdaptiveNavBarMetrics(
    navBottomDp: Dp,
    tappableBottomDp: Dp,
    screenHeightDp: Int,
    screenWidthDp: Int,
): AdaptiveNavBarMetrics {
    val isCompact = screenHeightDp < 700 || screenWidthDp < 360
    val isTall = screenHeightDp >= 860 && screenWidthDp >= 400
    return when {
        tappableBottomDp >= 24.dp || navBottomDp >= 36.dp -> AdaptiveNavBarMetrics(
            mode = SystemNavMode.BUTTONS,
            barHeight = when {
                isCompact -> 60.dp
                isTall -> 66.dp
                else -> 64.dp
            },
            bottomInset = navBottomDp.coerceAtLeast(0.dp),
        )
        navBottomDp >= 10.dp -> AdaptiveNavBarMetrics(
            mode = SystemNavMode.GESTURE_PILL,
            barHeight = when {
                isCompact -> 64.dp
                isTall -> 72.dp
                else -> 68.dp
            },
            bottomInset = navBottomDp,
        )
        else -> AdaptiveNavBarMetrics(
            mode = SystemNavMode.FULLSCREEN_SWIPE,
            barHeight = when {
                isCompact -> 64.dp
                isTall -> 72.dp
                else -> 68.dp
            },
            bottomInset = navBottomDp.coerceAtLeast(8.dp),
        )
    }
}

internal fun resolveSwipeTargetTab(
    startSelected: Int,
    startX: Float,
    endX: Float,
    endSlot: Float,
    tabCount: Int,
    isRtl: Boolean,
    flickThresholdPx: Float,
): Int {
    if (tabCount <= 1) return 0
    val hovered = endSlot.roundToInt().coerceIn(0, tabCount - 1)
    if (hovered != startSelected) return hovered
    val deltaX = endX - startX
    val signedDelta = if (isRtl) -deltaX else deltaX
    return if (abs(signedDelta) >= flickThresholdPx) {
        (startSelected + if (signedDelta > 0f) 1 else -1).coerceIn(0, tabCount - 1)
    } else {
        startSelected
    }
}

private fun dragGlassPose(slot: Float, stretch: Float, count: Int): GlassPose =
    GlassPose(
        carrier = slot,
        stretch = stretch,
        lift = FloatArray(count) { i -> (1f - abs(i - slot)).coerceIn(0f, 1f) },
    )

private fun seg(t: Float, start: Float, end: Float, e: Easing): Float =
    e.transform(((t - start) / (end - start)).coerceIn(0f, 1f))

private fun mix(a: Float, b: Float, f: Float): Float = a + (b - a) * f

private fun pose(from: GlassPose, to: Int, t: Float, hop: Hop, layout: GlassLayout): GlassPose {
    val stretch = if (t < hop.peak) mix(from.stretch, 1.03f, seg(t, 0f, hop.peak, EaseOut))
    else mix(1.03f, 1f, seg(t, hop.peak, hop.duration, EaseInOut))
    val targetCarrier = if (to < 0) from.carrier else to.toFloat()
    return GlassPose(
        carrier = mix(from.carrier, targetCarrier, seg(t, 0f, hop.duration, EaseInOut)),
        stretch = stretch,
        lift = FloatArray(layout.count) { i ->
            val startLift = from.lift.getOrElse(i) { 0f }
            if (i == to) mix(startLift, 1f, seg(t, hop.arrive, hop.duration, EaseInOut))
            else mix(startLift, 0f, seg(t, 0f, hop.leave, EaseInOut))
        },
    )
}

private fun poseInto(from: GlassPose, to: Int, t: Float, hop: Hop, out: MutableGlassPose) {
    out.stretch = if (t < hop.peak) mix(from.stretch, 1.03f, seg(t, 0f, hop.peak, EaseOut))
    else mix(1.03f, 1f, seg(t, hop.peak, hop.duration, EaseInOut))
    val targetCarrier = if (to < 0) from.carrier else to.toFloat()
    out.carrier = mix(from.carrier, targetCarrier, seg(t, 0f, hop.duration, EaseInOut))
    val lift = out.lift
    val arriveF = seg(t, hop.arrive, hop.duration, EaseInOut)
    val leaveF = seg(t, 0f, hop.leave, EaseInOut)
    for (i in lift.indices) {
        val startLift = from.lift.getOrElse(i) { 0f }
        lift[i] = if (i == to) mix(startLift, 1f, arriveF) else mix(startLift, 0f, leaveF)
    }
}

private val InterMedium = FontFamily(Font(com.harmony.feature.player.R.font.inter_medium, FontWeight.Medium))
private const val FRAME_MS = 16f

/**
 * The phone's bottom bar: Listen · Online · Library · Add on the liquid glass of the
 * Figma reference. It reaches the bottom of the screen (its 98 dp plus the
 * gesture inset); the notch and its pill sit in its top edge.
 */
@Composable
fun LiquidGlassNavBar(
    tabs: List<GlassTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** The gesture area the bar covers; the system's navigation inset unless given (the frame's is 24 dp). */
    gestureInset: Dp? = null,
    /** The page ground colour shown inside the bar's top notch. */
    notchColor: Color = Room.ground,
    /** Optional explicit height for the interactive bar row above the bottom inset. */
    barHeight: Dp? = null,
) {
    if (tabs.isEmpty()) return
    val selected = selectedIndex.coerceIn(0, tabs.lastIndex)
    val measurer = rememberTextMeasurer()
    val labelStyle = remember {
        TextStyle(fontFamily = InterMedium, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 1.3.em, color = Glass.Mint)
    }
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val navBottomDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val tappableBottomDp = with(density) { WindowInsets.tappableElement.getBottom(this).toDp() }
    val adaptive = remember(navBottomDp, tappableBottomDp, config.screenHeightDp, config.screenWidthDp) {
        resolveAdaptiveNavBarMetrics(
            navBottomDp = navBottomDp,
            tappableBottomDp = tappableBottomDp,
            screenHeightDp = config.screenHeightDp,
            screenWidthDp = config.screenWidthDp,
        )
    }
    val resolvedBarHeight = barHeight ?: if (gestureInset != null) Glass.BAR_H.dp else adaptive.barHeight
    val resolvedBottomInset = gestureInset ?: adaptive.bottomInset
    val labels = remember(tabs, density) { tabs.map { measurer.measure(it.label, labelStyle) } }
    val glyphs = remember(tabs) {
        tabs.map { tab -> tab.glyph.strokes.map { PathParser().parsePathString(it.path).toPath() } }
    }
    val strokeStyles = remember(tabs) {
        tabs.map { tab -> tab.glyph.strokes.map { Stroke(it.width, cap = it.cap, join = it.join) } }
    }
    val still = com.harmony.core.ui.theme.reducedMotion
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val haptics = LocalHapticFeedback.current

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val layout = remember(maxWidth, tabs.size, isRtl) { GlassLayout(maxWidth.value, tabs.size, isRtl) }
        val clock = remember { Animatable(0f) }
        var from by remember(layout) { mutableStateOf(layout.rest(selected)) }
        var target by remember(layout) { mutableStateOf(selected) }
        var hop by remember { mutableStateOf(hopBetween(0, 1)) }
        var dragPose by remember(layout) { mutableStateOf<GlassPose?>(null) }
        var dragHandoff by remember(layout) { mutableStateOf(false) }
        var pendingTarget by remember(layout) { mutableStateOf<Int?>(null) }
        var settleTrigger by remember(layout) { mutableIntStateOf(0) }
        LaunchedEffect(pendingTarget) {
            if (pendingTarget != null) {
                delay(120)
                if (pendingTarget != null) {
                    pendingTarget = null
                    settleTrigger++
                }
            }
        }
        LaunchedEffect(selected, layout, settleTrigger) {
            if (dragHandoff) {
                val waitingFor = pendingTarget
                if (waitingFor != null && selected != waitingFor) {
                    return@LaunchedEffect
                }
                val releasePose = dragPose ?: from
                from = releasePose
                val changedTab = selected != target
                val dist = abs(releasePose.carrier - selected.toFloat())
                hop = Hop(
                    duration = (160f + 140f * dist).coerceIn(160f, 360f),
                    peak = 60f,
                    leave = 80f,
                    arrive = 90f,
                )
                target = selected
                clock.snapTo(0f)
                dragHandoff = false
                pendingTarget = null
                dragPose = null
                val end = if (changedTab) hop.duration + SETTLE_MS else hop.duration
                if (still) clock.snapTo(end)
                else clock.animateTo(end, tween(end.toInt().coerceAtLeast(0), easing = LinearEasing))
                return@LaunchedEffect
            }
            if (selected != target) {
                // From wherever the bar is now, even mid-change.
                from = pose(from, target, clock.value, hop, layout)
                hop = hopBetween(Math.round(from.carrier), selected)
                target = selected
                // The tap was a frame ago (it took one to get here): start a frame in, as the timeline does at the tap.
                clock.snapTo(FRAME_MS)
            } else if (clock.value == 0f) {
                clock.snapTo(hop.duration + SETTLE_MS)
                return@LaunchedEffect
            }
            // The change, then the new tab's icon settling.
            val end = hop.duration + SETTLE_MS
            if (still) clock.snapTo(end)
            else clock.animateTo(end, tween((end - clock.value).toInt().coerceAtLeast(0), easing = LinearEasing))
        }
        Spacer(
            Modifier
                .matchParentSize()
                .drawWithCache {
                    if (size.width <= 0f || size.height <= 0f || layout.width <= 0f) {
                        return@drawWithCache onDrawBehind {}
                    }
                    val cache = GlassDrawCache(
                        w = layout.width,
                        h = size.height / this.density,
                        u = this.density,
                        isRtl = layout.isRtl,
                        tabCount = layout.count,
                    )
                    onDrawBehind {
                        val activeDrag = dragPose
                        if (activeDrag != null) {
                            cache.pose.carrier = activeDrag.carrier
                            cache.pose.stretch = activeDrag.stretch
                            for (i in cache.pose.lift.indices) {
                                cache.pose.lift[i] = activeDrag.lift.getOrElse(i) { 0f }
                            }
                            drawGlass(
                                cache = cache,
                                layout = layout,
                                tabs = tabs,
                                glyphs = glyphs,
                                strokeStyles = strokeStyles,
                                labels = labels,
                                landed = -1,
                                settling = 0f,
                                notchColor = notchColor,
                            )
                            return@onDrawBehind
                        }
                        val t = clock.value
                        val currentHop = hop
                        val currentTarget = target
                        poseInto(from, currentTarget, t, currentHop, cache.pose)
                        val settling = if (still) 0f else t - currentHop.duration
                        drawGlass(
                            cache = cache,
                            layout = layout,
                            tabs = tabs,
                            glyphs = glyphs,
                            strokeStyles = strokeStyles,
                            labels = labels,
                            landed = currentTarget,
                            settling = settling,
                            notchColor = notchColor,
                        )
                    }
                },
        )
        Column(Modifier.fillMaxWidth()) {
            val densityPx = density.density.coerceAtLeast(1f)
            val flickThresholdPx = 24f * densityPx
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(resolvedBarHeight)
                    .pointerInput(layout, densityPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startX = down.position.x
                            var smoothedStretch = 1f
                            val dragStart = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                            } ?: return@awaitEachGesture
                            dragHandoff = false
                            pendingTarget = null
                            var lastX = dragStart.position.x
                            val startSelected = currentSelected
                            val startSlot = layout.slotAt(lastX / densityPx)
                            var lastHapticIdx = startSlot.roundToInt().coerceIn(0, layout.count - 1)
                            dragPose = dragGlassPose(startSlot, 1.02f, layout.count)
                            if (lastHapticIdx != startSelected) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            val completed = horizontalDrag(down.id) { change ->
                                val x = change.position.x
                                val dxDp = abs(x - lastX) / densityPx
                                lastX = x
                                val targetStretch = 1f + (dxDp / 24f).coerceAtMost(0.05f)
                                smoothedStretch = smoothedStretch * 0.6f + targetStretch * 0.4f
                                val s = layout.slotAt(x / densityPx)
                                dragPose = dragGlassPose(s, smoothedStretch, layout.count)
                                val hoveredIdx = s.roundToInt().coerceIn(0, layout.count - 1)
                                if (hoveredIdx != lastHapticIdx) {
                                    lastHapticIdx = hoveredIdx
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                change.consume()
                            }
                            val finalPose = dragPose
                            if (finalPose != null) {
                                from = finalPose
                                dragHandoff = true
                                if (completed) {
                                    val targetTab = resolveSwipeTargetTab(
                                        startSelected = startSelected,
                                        startX = startX,
                                        endX = lastX,
                                        endSlot = finalPose.carrier,
                                        tabCount = layout.count,
                                        isRtl = layout.isRtl,
                                        flickThresholdPx = flickThresholdPx,
                                    )
                                    if (targetTab != currentSelected) {
                                        pendingTarget = targetTab
                                        currentOnSelect(targetTab)
                                    } else {
                                        pendingTarget = null
                                        settleTrigger++
                                    }
                                } else {
                                    pendingTarget = null
                                    settleTrigger++
                                }
                            }
                        }
                    }
                    .selectableGroup(),
            ) {
                tabs.forEachIndexed { i, tab ->
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .selectable(
                                selected = i == selected,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { if (dragPose == null && !dragHandoff) onSelect(i) },
                            )
                            .semantics { contentDescription = tab.label },
                    )
                }
            }
            // The bar runs on under the gesture handle to the screen's edge.
            Spacer(Modifier.fillMaxWidth().height(resolvedBottomInset))
        }
    }
}

/** "Open curved shoulder recess" below the bar's edge, for a pill centred at [c]: down to 58, its floor 44..86 of 130. */
private fun notch(c: Float): Path = Path().apply {
    val x = c - 65f
    moveTo(x - 1f, -1f)
    lineTo(x, 0f)
    cubicTo(x + 11f, 0f, x + 10f, 8f, x + 11f, 22f)
    cubicTo(x + 12f, 43f, x + 22f, 58f, x + 44f, 58f)
    lineTo(x + 86f, 58f)
    cubicTo(x + 108f, 58f, x + 118f, 43f, x + 119f, 22f)
    cubicTo(x + 120f, 8f, x + 119f, 0f, x + 130f, 0f)
    lineTo(x + 131f, -1f)
    close()
}

/** "Fine cutout edge highlight": the notch's outline, 1.5 dp inside the bar. */
private fun edge(c: Float): Path = Path().apply {
    val x = c - 65f
    moveTo(x, 1.5f)
    cubicTo(x + 11f, 1.5f, x + 10f, 9.5f, x + 11f, 23.5f)
    cubicTo(x + 12f, 44.5f, x + 22f, 59.5f, x + 44f, 59.5f)
    lineTo(x + 86f, 59.5f)
    cubicTo(x + 108f, 59.5f, x + 118f, 44.5f, x + 119f, 23.5f)
    cubicTo(x + 120f, 9.5f, x + 119f, 1.5f, x + 130f, 1.5f)
}

/** A blurred paint: CSS blur [cssBlur] (Figma's number) in the dp space the canvas is scaled to. */
private fun blurPaint(color: Color, cssBlur: Float, u: Float) = android.graphics.Paint().apply {
    isAntiAlias = true
    this.color = color.toArgb()
    // sigma = blur / 2; Skia: sigma = 0.57735 r + 0.5 (device px). The canvas is scaled by u, and the blur with it.
    maskFilter = android.graphics.BlurMaskFilter(((cssBlur / 2f * u - 0.5f) / 0.57735f).coerceAtLeast(0.1f) / u, android.graphics.BlurMaskFilter.Blur.NORMAL)
}

private fun buildInnerShadowRing(shape: android.graphics.Path, bounds: Rect): android.graphics.Path =
    android.graphics.Path().apply {
        fillType = android.graphics.Path.FillType.EVEN_ODD
        addRect(
            bounds.left - 40f,
            bounds.top - 40f,
            bounds.right + 40f,
            bounds.bottom + 40f,
            android.graphics.Path.Direction.CW,
        )
        addPath(shape)
    }

/** Inner shadows of [shape]: [dy] offset, using pre-built [ring] and blurred [paint]. */
private fun DrawScope.drawCachedInnerShadow(
    shape: android.graphics.Path,
    ring: android.graphics.Path,
    dy: Float,
    paint: android.graphics.Paint,
) {
    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        nc.save()
        nc.clipPath(shape)
        nc.translate(0f, dy)
        nc.drawPath(ring, paint)
        nc.restore()
    }
}

/**
 * Size- and density-dependent geometry, paints, and brushes cached across
 * animation frames so tab transitions allocate nothing per frame.
 */
private class GlassDrawCache(
    val w: Float,
    val h: Float,
    val u: Float,
    isRtl: Boolean,
    tabCount: Int,
) {
    val pose = MutableGlassPose(0f, 1f, FloatArray(tabCount))

    val barSize = Size(w, h)
    val backdropBrush = Brush.horizontalGradient(*Glass.Backdrop, startX = if (isRtl) w else 0f, endX = if (isRtl) 0f else w)
    val shadeBrush = Brush.verticalGradient(*Glass.Shade, startY = 0f, endY = h)

    // "Soft mint reflection" and "Deep jade reflection": blurred ellipses (stdDeviation 13.5 and 15).
    val mintBlurPaint = blurPaint(Color(0xFFB6E9CF).copy(alpha = 0.19f), 27f, u)
    val jadeBlurPaint = blurPaint(Color(0xFF76AC90).copy(alpha = 0.21f), 30f, u)
    val mintLeft = if (isRtl) w - 182f else -48f
    val mintRight = if (isRtl) w + 48f else 182f
    private val jx = w - 393f + 226f
    val jadeLeft = if (isRtl) w - (jx + 231f) else jx
    val jadeRight = if (isRtl) w - jx else jx + 231f

    private val bottomCorner = Glass.CORNER.coerceAtMost(h * 0.45f)
    val surfacePath = Path().apply {
        addRoundRect(
            RoundRect(
                0f, 0f, w, h,
                topLeftCornerRadius = CornerRadius.Zero, topRightCornerRadius = CornerRadius.Zero,
                bottomLeftCornerRadius = CornerRadius(bottomCorner), bottomRightCornerRadius = CornerRadius(bottomCorner),
            ),
        )
    }
    val surfaceAndroidPath = surfacePath.asAndroidPath()
    val surfaceBrush = Brush.verticalGradient(*Glass.Surface, startY = 0f, endY = h)
    val surfaceInnerRing = buildInnerShadowRing(surfaceAndroidPath, Rect(0f, 0f, w, h))
    val surfaceShadowDarkPaint = blurPaint(Color(12, 14, 12).copy(alpha = 0.3f), 9f, u)
    val surfaceShadowLightPaint = blurPaint(Color(182, 233, 207).copy(alpha = 0.16f), 2f, u)

    // The rim: 0.9 inside the rounded shape.
    private val rimBottomCorner = (bottomCorner - 0.45f).coerceAtLeast(0f)
    val rimPath = Path().apply {
        addRoundRect(
            RoundRect(
                0.45f, 0.45f, (w - 0.45f).coerceAtLeast(0.45f), (h - 0.45f).coerceAtLeast(0.45f),
                topLeftCornerRadius = CornerRadius.Zero, topRightCornerRadius = CornerRadius.Zero,
                bottomLeftCornerRadius = CornerRadius(rimBottomCorner), bottomRightCornerRadius = CornerRadius(rimBottomCorner),
            ),
        )
    }
    val rimBrush = Brush.verticalGradient(*Glass.SurfaceRim, startY = 0f, endY = h)
    val rimStroke = Stroke(0.9f)

    // Notch and cutout highlight anchored at x = 0, translated to the carrier centre each frame.
    val edgePath = edge(0f)
    val edgeBrush = Brush.horizontalGradient(*Glass.Edge, startX = if (isRtl) 65f else -65f, endX = if (isRtl) -65f else 65f)
    val edgeStroke = Stroke(1f)
    val notchPath = notch(0f)

    // Pill geometry and shaders anchored at x = 0, translated and stretched about (0, PILL_H / 2).
    val pillLeft = -Glass.PILL_W / 2f
    val pillRight = Glass.PILL_W / 2f
    val pillPath = Path().apply {
        addRoundRect(RoundRect(pillLeft, 0f, pillRight, Glass.PILL_H, CornerRadius(22f)))
    }
    val pillAndroidPath = pillPath.asAndroidPath()
    val pillInnerRing = buildInnerShadowRing(pillAndroidPath, Rect(pillLeft, 0f, pillRight, Glass.PILL_H))
    val lightBodyBrush: Brush = run {
        // CSS 123.68deg across the 92 x 44 box: from its top-left toward its bottom-right (mirrored in RTL).
        val a = Math.toRadians(123.67685507897633)
        val dx = (if (isRtl) -sin(a) else sin(a)).toFloat()
        val dy = (-cos(a)).toFloat()
        val half = (abs(Glass.PILL_W * dx) + abs(Glass.PILL_H * dy)) / 2f
        val mid = Offset(0f, Glass.PILL_H / 2f)
        Brush.linearGradient(*Glass.LightBody, start = mid - Offset(dx, dy) * half, end = mid + Offset(dx, dy) * half)
    }
    val lightGlazeBrush = Brush.verticalGradient(*Glass.LightGlaze, startY = 0f, endY = Glass.PILL_H)
    val pillDimColor = Color.Black.copy(alpha = 0.32f)
    val pillDropShadowPaint = blurPaint(Color(12, 14, 12).copy(alpha = 0.54f), 10f, u)
    val pillFillBrush = Brush.verticalGradient(*Glass.PillFill, startY = 0f, endY = Glass.PILL_H)
    val pillInnerDarkPaint = blurPaint(Color(12, 14, 12).copy(alpha = 0.32f), 5f, u)
    val pillInnerLightPaint = blurPaint(Color(182, 233, 207).copy(alpha = 0.24f), 2f, u)
    val pillRimBrush = Brush.verticalGradient(*Glass.PillRim, startY = 0f, endY = Glass.PILL_H)
    val pillRimTopLeft = Offset(pillLeft + 0.5f, 0.5f)
    val pillRimSize = Size(Glass.PILL_W - 1f, Glass.PILL_H - 1f)
    val pillRimCorner = CornerRadius(21.5f)
    val pillRimStroke = Stroke(1f)
    val pillPivot = Offset(0f, Glass.PILL_H / 2f)
}

private fun DrawScope.drawGlass(
    cache: GlassDrawCache,
    layout: GlassLayout,
    tabs: List<GlassTab>,
    glyphs: List<List<Path>>,
    strokeStyles: List<List<Stroke>>,
    labels: List<TextLayoutResult>,
    landed: Int,
    settling: Float,
    notchColor: Color,
) {
    val u = cache.u
    val pose = cache.pose
    scale(u, u, pivot = Offset.Zero) {
        val w = cache.w
        val h = cache.h
        val c = layout.centre(pose.carrier)

        // The backdrop fills the whole bar, square at its foot; the rim is rounded inside it.
        clipRect(0f, 0f, w, h) {
            drawRect(cache.backdropBrush, size = cache.barSize)
            drawRect(cache.shadeBrush, size = cache.barSize)
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                nc.drawOval(cache.mintLeft, -34f, cache.mintRight, 73f, cache.mintBlurPaint)
                nc.drawOval(cache.jadeLeft, -32f, cache.jadeRight, 79f, cache.jadeBlurPaint)
            }
        }
        drawPath(cache.surfacePath, cache.surfaceBrush)
        drawCachedInnerShadow(cache.surfaceAndroidPath, cache.surfaceInnerRing, -2f, cache.surfaceShadowDarkPaint)
        drawCachedInnerShadow(cache.surfaceAndroidPath, cache.surfaceInnerRing, 1f, cache.surfaceShadowLightPaint)
        drawPath(cache.rimPath, cache.rimBrush, style = cache.rimStroke)

        // The highlight along the notch, then the notch itself in the page's colour (only below the bar's edge).
        translate(left = c, top = 0f) {
            drawPath(cache.edgePath, cache.edgeBrush, style = cache.edgeStroke)
        }
        clipRect(0f, 0f, w, h) {
            translate(left = c, top = 0f) {
                drawPath(cache.notchPath, notchColor)
            }
        }

        // The refraction light and the pill, stretched about their centre.
        withTransform({
            translate(left = c, top = 0f)
            scale(pose.stretch, 1f, pivot = cache.pillPivot)
        }) {
            drawPath(cache.pillPath, cache.lightBodyBrush)
            drawPath(cache.pillPath, cache.lightGlazeBrush)
            // The pill's Glass effect (refraction 0.67) dims what shows through it by about a third, as Figma renders it.
            drawPath(cache.pillPath, cache.pillDimColor)
            // Shadow 0 5 10, outside the pill only (CSS box-shadow).
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                nc.save()
                nc.clipOutPath(cache.pillAndroidPath)
                nc.drawRoundRect(cache.pillLeft, 5f, cache.pillRight, Glass.PILL_H + 5f, 22f, 22f, cache.pillDropShadowPaint)
                nc.restore()
            }
            drawPath(cache.pillPath, cache.pillFillBrush)
            drawCachedInnerShadow(cache.pillAndroidPath, cache.pillInnerRing, -1f, cache.pillInnerDarkPaint)
            drawCachedInnerShadow(cache.pillAndroidPath, cache.pillInnerRing, 1f, cache.pillInnerLightPaint)
            drawRoundRect(
                cache.pillRimBrush,
                topLeft = cache.pillRimTopLeft,
                size = cache.pillRimSize,
                cornerRadius = cache.pillRimCorner,
                style = cache.pillRimStroke,
            )
        }

        // The tabs: the selected one's icon raised, mint, with its name under it.
        glyphs.indices.forEach { i ->
            val s = pose.lift[i]
            val centre = layout.centre(i.toFloat())
            val color = lerp(Glass.Rest, Glass.Mint, s)
            translate(centre - Glass.ICON / 2f, Glass.ICON_TOP - Glass.LIFT * s) {
                val strokes = tabs[i].glyph.strokes
                val settles = if (i == landed && settling > 0f) Settles[tabs[i].glyph] else null
                strokes.forEachIndexed { k, stroke ->
                    val m = settles?.getOrNull(k)
                    val style = strokeStyles[i][k]
                    if (m != null) {
                        val pivot = stroke.box.center
                        withTransform({
                            translate(m.shiftX?.at(settling) ?: 0f, m.shiftY?.at(settling) ?: 0f)
                            rotate(Math.toDegrees((m.rotate?.at(settling) ?: 0f).toDouble()).toFloat(), pivot)
                            scale(m.scaleX?.at(settling) ?: 1f, m.scaleY?.at(settling) ?: 1f, pivot)
                        }) {
                            drawPath(glyphs[i][k], color, style = style)
                        }
                    } else {
                        drawPath(glyphs[i][k], color, style = style)
                    }
                }
            }
            if (s > 0.003f) {
                val text = labels[i]
                scale(1f / u, 1f / u, pivot = Offset.Zero) {
                    drawText(text, topLeft = Offset((centre * u) - text.size.width / 2f, Glass.LABEL_TOP * u), alpha = s)
                }
            }
        }
    }
}

/** Width of the detached iPad-style floating Liquid Glass navigation rail. */
val DetachedRailWidth: Dp = 80.dp

/** Horizontal margin keeping the floating rail detached from the screen edge. */
val DetachedRailMargin: Dp = 16.dp

/** Total horizontal clearance reserved by pages when the detached rail is visible. */
val DetachedRailClearance: Dp = DetachedRailMargin + DetachedRailWidth + 12.dp

/** Utility destinations pinned in their own floating glass capsule beneath the rail. */
enum class GlassRailUtility { Sound, Settings }

data class GlassRailUtilityAction(
    val utility: GlassRailUtility,
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

@Stable
private class GlassRailLayout(
    val width: Float,
    val verticalPad: Float,
    val slotHeight: Float,
    val count: Int,
) {
    fun centreY(slot: Float): Float = verticalPad + slotHeight * (slot + 0.5f)
    fun slotAtY(yDp: Float): Float {
        if (count <= 1 || slotHeight <= 0f) return 0f
        return ((yDp - verticalPad - slotHeight * 0.5f) / slotHeight).coerceIn(0f, (count - 1).toFloat())
    }
    fun rest(selected: Int): GlassPose =
        GlassPose(
            carrier = if (selected in 0 until count) selected.toFloat() else 0f,
            stretch = 1f,
            lift = FloatArray(count) { if (it == selected) 1f else 0f },
        )
}

/**
 * Detached floating iPadOS-style Liquid Glass navigation rail on the left edge
 * of tablets: identical glass material, mint rim, reflections, floating pill
 * and vector landing motion as [LiquidGlassNavBar], with vertical glide/swipe
 * between tabs and a detached floating utility capsule (Sound & Settings).
 */
@Composable
fun LiquidGlassNavRail(
    tabs: List<GlassTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    utilities: List<GlassRailUtilityAction> = emptyList(),
    activeUtility: GlassRailUtility? = null,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    val selected = if (selectedIndex in tabs.indices) selectedIndex else -1
    val config = LocalConfiguration.current
    val compactHeight = config.screenHeightDp < 540
    val slotHeightDp = if (compactHeight) 62.dp else 72.dp
    val verticalPadDp = if (compactHeight) 10.dp else 14.dp
    val railHeightDp = slotHeightDp * tabs.size + verticalPadDp * 2
    val pillW = 64f
    val pillH = if (compactHeight) 52f else 58f
    val capsuleCorner = 30f

    val measurer = rememberTextMeasurer()
    val labelStyle = remember {
        TextStyle(fontFamily = InterMedium, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 1.3.em, color = Glass.Mint)
    }
    val density = LocalDensity.current
    val labels = remember(tabs, density) { tabs.map { measurer.measure(it.label, labelStyle) } }
    val glyphs = remember(tabs) {
        tabs.map { tab -> tab.glyph.strokes.map { PathParser().parsePathString(it.path).toPath() } }
    }
    val strokeStyles = remember(tabs) {
        tabs.map { tab -> tab.glyph.strokes.map { Stroke(it.width, cap = it.cap, join = it.join) } }
    }
    val still = com.harmony.core.ui.theme.reducedMotion
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val haptics = LocalHapticFeedback.current
    val pillAlpha by animateFloatAsState(
        targetValue = if (selected >= 0) 1f else 0f,
        animationSpec = tween(durationMillis = if (still) 0 else 180),
        label = "rail-pill-alpha",
    )

    val railLayout = remember(tabs.size, verticalPadDp, slotHeightDp) {
        GlassRailLayout(
            width = DetachedRailWidth.value,
            verticalPad = verticalPadDp.value,
            slotHeight = slotHeightDp.value,
            count = tabs.size,
        )
    }

    Column(
        modifier = modifier.padding(start = DetachedRailMargin, top = 12.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compactHeight) 8.dp else 12.dp),
    ) {
        Box(
            Modifier
                .width(DetachedRailWidth)
                .height(railHeightDp),
        ) {
            val clock = remember { Animatable(0f) }
            var from by remember(railLayout) { mutableStateOf(railLayout.rest(selected)) }
            var target by remember(railLayout) { mutableStateOf(selected) }
            var hop by remember(railLayout) { mutableStateOf(hopBetween(0, 1)) }
            var dragPose by remember(railLayout) { mutableStateOf<GlassPose?>(null) }
            var dragHandoff by remember(railLayout) { mutableStateOf(false) }
            var pendingTarget by remember(railLayout) { mutableStateOf<Int?>(null) }
            var settleTrigger by remember(railLayout) { mutableIntStateOf(0) }

            LaunchedEffect(pendingTarget) {
                if (pendingTarget != null) {
                    delay(120)
                    if (pendingTarget != null) {
                        pendingTarget = null
                        settleTrigger++
                    }
                }
            }

            LaunchedEffect(selected, railLayout, settleTrigger) {
                if (dragHandoff) {
                    val waitingFor = pendingTarget
                    if (waitingFor != null && selected != waitingFor) {
                        return@LaunchedEffect
                    }
                    val releasePose = dragPose ?: from
                    from = releasePose
                    val changedTab = selected != target && selected >= 0
                    val dist = if (selected >= 0) abs(releasePose.carrier - selected.toFloat()) else 0.5f
                    hop = Hop(
                        duration = (160f + 140f * dist).coerceIn(160f, 360f),
                        peak = 60f,
                        leave = 80f,
                        arrive = 90f,
                    )
                    target = selected
                    clock.snapTo(0f)
                    dragHandoff = false
                    pendingTarget = null
                    dragPose = null
                    val end = if (changedTab) hop.duration + SETTLE_MS else hop.duration
                    if (still) clock.snapTo(end)
                    else clock.animateTo(end, tween(end.toInt().coerceAtLeast(0), easing = LinearEasing))
                    return@LaunchedEffect
                }
                if (selected != target) {
                    from = poseRail(from, target, clock.value, hop, railLayout)
                    val fromIdx = Math.round(from.carrier).coerceIn(0, railLayout.count - 1)
                    hop = if (selected >= 0) hopBetween(fromIdx, selected) else hopBetween(0, 1)
                    target = selected
                    clock.snapTo(FRAME_MS)
                } else if (clock.value == 0f) {
                    clock.snapTo(hop.duration + SETTLE_MS)
                    return@LaunchedEffect
                }
                val end = if (selected >= 0) hop.duration + SETTLE_MS else hop.duration
                if (still) clock.snapTo(end)
                else clock.animateTo(end, tween((end - clock.value).toInt().coerceAtLeast(0), easing = LinearEasing))
            }

            Spacer(
                Modifier
                    .matchParentSize()
                    .drawWithCache {
                        if (size.width <= 0f || size.height <= 0f) {
                            return@drawWithCache onDrawBehind {}
                        }
                        val cache = GlassRailDrawCache(
                            w = size.width / this.density,
                            h = size.height / this.density,
                            u = this.density,
                            corner = capsuleCorner,
                            pillW = pillW,
                            pillH = pillH,
                            tabCount = railLayout.count,
                        )
                        onDrawBehind {
                            val activeDrag = dragPose
                            if (activeDrag != null) {
                                cache.pose.carrier = activeDrag.carrier
                                cache.pose.stretch = activeDrag.stretch
                                for (i in cache.pose.lift.indices) {
                                    cache.pose.lift[i] = activeDrag.lift.getOrElse(i) { 0f }
                                }
                                drawGlassRail(
                                    cache = cache,
                                    layout = railLayout,
                                    tabs = tabs,
                                    glyphs = glyphs,
                                    strokeStyles = strokeStyles,
                                    labels = labels,
                                    landed = -1,
                                    settling = 0f,
                                    pillAlpha = 1f,
                                )
                                return@onDrawBehind
                            }
                            val t = clock.value
                            val currentHop = hop
                            val currentTarget = target
                            poseRailInto(from, currentTarget, t, currentHop, cache.pose)
                            val settling = if (still || currentTarget < 0) 0f else t - currentHop.duration
                            drawGlassRail(
                                cache = cache,
                                layout = railLayout,
                                tabs = tabs,
                                glyphs = glyphs,
                                strokeStyles = strokeStyles,
                                labels = labels,
                                landed = currentTarget,
                                settling = settling,
                                pillAlpha = pillAlpha,
                            )
                        }
                    },
            )

            val densityPx = density.density.coerceAtLeast(1f)
            val flickThresholdPx = 22f * densityPx
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(vertical = verticalPadDp)
                    .pointerInput(railLayout, densityPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startY = down.position.y
                            var smoothedStretch = 1f
                            val dragStart = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
                                change.consume()
                            } ?: return@awaitEachGesture
                            dragHandoff = false
                            pendingTarget = null
                            var lastY = dragStart.position.y
                            // Position coordinates on this Column already omit top verticalPadDp, so add it back for layout.slotAtY.
                            val padPx = verticalPadDp.value * densityPx
                            val startSlot = railLayout.slotAtY((lastY + padPx) / densityPx)
                            val startSelected = if (currentSelected >= 0) currentSelected else startSlot.roundToInt().coerceIn(0, railLayout.count - 1)
                            var lastHapticIdx = startSlot.roundToInt().coerceIn(0, railLayout.count - 1)
                            dragPose = dragGlassPose(startSlot, 1.02f, railLayout.count)
                            if (lastHapticIdx != currentSelected) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            val completed = verticalDrag(down.id) { change ->
                                val y = change.position.y
                                val dyDp = abs(y - lastY) / densityPx
                                lastY = y
                                val targetStretch = 1f + (dyDp / 24f).coerceAtMost(0.05f)
                                smoothedStretch = smoothedStretch * 0.6f + targetStretch * 0.4f
                                val s = railLayout.slotAtY((y + padPx) / densityPx)
                                dragPose = dragGlassPose(s, smoothedStretch, railLayout.count)
                                val hoveredIdx = s.roundToInt().coerceIn(0, railLayout.count - 1)
                                if (hoveredIdx != lastHapticIdx) {
                                    lastHapticIdx = hoveredIdx
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                change.consume()
                            }
                            val finalPose = dragPose
                            if (finalPose != null) {
                                from = finalPose
                                dragHandoff = true
                                if (completed) {
                                    val targetTab = resolveSwipeTargetTab(
                                        startSelected = startSelected,
                                        startX = startY,
                                        endX = lastY,
                                        endSlot = finalPose.carrier,
                                        tabCount = railLayout.count,
                                        isRtl = false,
                                        flickThresholdPx = flickThresholdPx,
                                    )
                                    if (targetTab != currentSelected) {
                                        pendingTarget = targetTab
                                        currentOnSelect(targetTab)
                                    } else {
                                        pendingTarget = null
                                        settleTrigger++
                                    }
                                } else {
                                    pendingTarget = null
                                    settleTrigger++
                                }
                            }
                        }
                    }
                    .selectableGroup(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                tabs.forEachIndexed { i, tab ->
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(slotHeightDp)
                            .selectable(
                                selected = i == selected,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { if (dragPose == null && !dragHandoff) onSelect(i) },
                            )
                            .semantics { contentDescription = tab.label },
                    )
                }
            }
        }

        if (utilities.isNotEmpty()) {
            GlassUtilityCapsule(
                utilities = utilities,
                activeUtility = activeUtility,
                compactHeight = compactHeight,
            )
        }
    }
}

@Composable
private fun GlassUtilityCapsule(
    utilities: List<GlassRailUtilityAction>,
    activeUtility: GlassRailUtility?,
    compactHeight: Boolean,
) {
    val itemHeight = if (compactHeight) 44.dp else 50.dp
    val padV = if (compactHeight) 8.dp else 10.dp
    val totalHeight = itemHeight * utilities.size + padV * 2
    val capsuleCorner = 28f

    Box(
        Modifier
            .width(DetachedRailWidth)
            .height(totalHeight),
    ) {
        Spacer(
            Modifier
                .matchParentSize()
                .drawWithCache {
                    if (size.width <= 0f || size.height <= 0f) return@drawWithCache onDrawBehind {}
                    val cache = GlassRailDrawCache(
                        w = size.width / this.density,
                        h = size.height / this.density,
                        u = this.density,
                        corner = capsuleCorner,
                        pillW = 54f,
                        pillH = 40f,
                        tabCount = 0,
                    )
                    onDrawBehind {
                        scale(cache.u, cache.u, pivot = Offset.Zero) {
                            drawCapsuleShell(cache)
                        }
                    }
                },
        )
        Column(
            Modifier
                .fillMaxSize()
                .padding(vertical = padV),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            utilities.forEach { action ->
                val active = action.utility == activeUtility
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(itemHeight)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = action.onClick,
                        )
                        .semantics { contentDescription = action.label },
                    contentAlignment = Alignment.Center,
                ) {
                    if (active) {
                        Box(
                            Modifier
                                .size(width = 56.dp, height = 40.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Glass.Mint.copy(alpha = 0.16f))
                                .border(1.dp, Glass.Mint.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
                        )
                    }
                    Icon(
                        action.icon,
                        contentDescription = null,
                        tint = if (active) Glass.Mint else Glass.Rest,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

private fun poseRail(from: GlassPose, to: Int, t: Float, hop: Hop, layout: GlassRailLayout): GlassPose {
    val stretch = if (t < hop.peak) mix(from.stretch, 1.03f, seg(t, 0f, hop.peak, EaseOut))
    else mix(1.03f, 1f, seg(t, hop.peak, hop.duration, EaseInOut))
    val targetCarrier = if (to < 0) from.carrier else to.toFloat()
    return GlassPose(
        carrier = mix(from.carrier, targetCarrier, seg(t, 0f, hop.duration, EaseInOut)),
        stretch = stretch,
        lift = FloatArray(layout.count) { i ->
            val startLift = from.lift.getOrElse(i) { 0f }
            if (i == to) mix(startLift, 1f, seg(t, hop.arrive, hop.duration, EaseInOut))
            else mix(startLift, 0f, seg(t, 0f, hop.leave, EaseInOut))
        },
    )
}

private fun poseRailInto(from: GlassPose, to: Int, t: Float, hop: Hop, out: MutableGlassPose) {
    out.stretch = if (t < hop.peak) mix(from.stretch, 1.03f, seg(t, 0f, hop.peak, EaseOut))
    else mix(1.03f, 1f, seg(t, hop.peak, hop.duration, EaseInOut))
    val targetCarrier = if (to < 0) from.carrier else to.toFloat()
    out.carrier = mix(from.carrier, targetCarrier, seg(t, 0f, hop.duration, EaseInOut))
    val lift = out.lift
    val arriveF = seg(t, hop.arrive, hop.duration, EaseInOut)
    val leaveF = seg(t, 0f, hop.leave, EaseInOut)
    for (i in lift.indices) {
        val startLift = from.lift.getOrElse(i) { 0f }
        lift[i] = if (i == to) mix(startLift, 1f, arriveF) else mix(startLift, 0f, leaveF)
    }
}

private class GlassRailDrawCache(
    val w: Float,
    val h: Float,
    val u: Float,
    val corner: Float,
    val pillW: Float,
    val pillH: Float,
    tabCount: Int,
) {
    val pose = MutableGlassPose(0f, 1f, FloatArray(tabCount))
    val capsuleSize = Size(w, h)
    val outerShadowPaint = blurPaint(Color(8, 12, 9).copy(alpha = 0.45f), 22f, u)
    val backdropBrush = Brush.verticalGradient(*Glass.Backdrop, startY = 0f, endY = h)
    val shadeBrush = Brush.verticalGradient(*Glass.Shade, startY = 0f, endY = h)
    val mintBlurPaint = blurPaint(Color(0xFFB6E9CF).copy(alpha = 0.19f), 27f, u)
    val jadeBlurPaint = blurPaint(Color(0xFF76AC90).copy(alpha = 0.21f), 30f, u)

    val surfacePath = Path().apply {
        addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(corner)))
    }
    val surfaceAndroidPath = surfacePath.asAndroidPath()
    val surfaceBrush = Brush.verticalGradient(*Glass.Surface, startY = 0f, endY = h)
    val surfaceInnerRing = buildInnerShadowRing(surfaceAndroidPath, Rect(0f, 0f, w, h))
    val surfaceShadowDarkPaint = blurPaint(Color(12, 14, 12).copy(alpha = 0.3f), 9f, u)
    val surfaceShadowLightPaint = blurPaint(Color(182, 233, 207).copy(alpha = 0.16f), 2f, u)

    val rimPath = Path().apply {
        addRoundRect(
            RoundRect(
                0.45f,
                0.45f,
                (w - 0.45f).coerceAtLeast(0.45f),
                (h - 0.45f).coerceAtLeast(0.45f),
                CornerRadius((corner - 0.45f).coerceAtLeast(0f)),
            ),
        )
    }
    val rimBrush = Brush.verticalGradient(*Glass.SurfaceRim, startY = 0f, endY = h)
    val rimStroke = Stroke(0.9f)

    val pillLeft = -pillW / 2f
    val pillRight = pillW / 2f
    val pillTop = -pillH / 2f
    val pillBottom = pillH / 2f
    val pillPath = Path().apply {
        addRoundRect(RoundRect(pillLeft, pillTop, pillRight, pillBottom, CornerRadius(22f)))
    }
    val pillAndroidPath = pillPath.asAndroidPath()
    val pillInnerRing = buildInnerShadowRing(pillAndroidPath, Rect(pillLeft, pillTop, pillRight, pillBottom))
    val lightBodyBrush: Brush = run {
        val a = Math.toRadians(123.67685507897633)
        val dx = sin(a).toFloat()
        val dy = (-cos(a)).toFloat()
        val half = (abs(pillW * dx) + abs(pillH * dy)) / 2f
        Brush.linearGradient(*Glass.LightBody, start = Offset(-dx, -dy) * half, end = Offset(dx, dy) * half)
    }
    val lightGlazeBrush = Brush.verticalGradient(*Glass.LightGlaze, startY = pillTop, endY = pillBottom)
    val pillDimColor = Color.Black.copy(alpha = 0.32f)
    val pillDropShadowPaint = blurPaint(Color(12, 14, 12).copy(alpha = 0.54f), 10f, u)
    val pillFillBrush = Brush.verticalGradient(*Glass.PillFill, startY = pillTop, endY = pillBottom)
    val pillInnerDarkPaint = blurPaint(Color(12, 14, 12).copy(alpha = 0.32f), 5f, u)
    val pillInnerLightPaint = blurPaint(Color(182, 233, 207).copy(alpha = 0.24f), 2f, u)
    val pillRimBrush = Brush.verticalGradient(*Glass.PillRim, startY = pillTop, endY = pillBottom)
    val pillRimTopLeft = Offset(pillLeft + 0.5f, pillTop + 0.5f)
    val pillRimSize = Size(pillW - 1f, pillH - 1f)
    val pillRimCorner = CornerRadius(21.5f)
    val pillRimStroke = Stroke(1f)
}

private fun DrawScope.drawCapsuleShell(cache: GlassRailDrawCache) {
    val w = cache.w
    val h = cache.h
    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        nc.save()
        nc.clipOutPath(cache.surfaceAndroidPath)
        nc.drawRoundRect(0f, 3f, w, h + 3f, cache.corner, cache.corner, cache.outerShadowPaint)
        nc.restore()
    }
    clipPath(cache.surfacePath) {
        drawRect(cache.backdropBrush, size = cache.capsuleSize)
        drawRect(cache.shadeBrush, size = cache.capsuleSize)
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.drawOval(-30f, -24f, w + 30f, h * 0.45f, cache.mintBlurPaint)
            nc.drawOval(-24f, h * 0.55f, w + 36f, h + 28f, cache.jadeBlurPaint)
        }
    }
    drawPath(cache.surfacePath, cache.surfaceBrush)
    drawCachedInnerShadow(cache.surfaceAndroidPath, cache.surfaceInnerRing, -2f, cache.surfaceShadowDarkPaint)
    drawCachedInnerShadow(cache.surfaceAndroidPath, cache.surfaceInnerRing, 1f, cache.surfaceShadowLightPaint)
    drawPath(cache.rimPath, cache.rimBrush, style = cache.rimStroke)
}

private fun DrawScope.drawGlassRail(
    cache: GlassRailDrawCache,
    layout: GlassRailLayout,
    tabs: List<GlassTab>,
    glyphs: List<List<Path>>,
    strokeStyles: List<List<Stroke>>,
    labels: List<TextLayoutResult>,
    landed: Int,
    settling: Float,
    pillAlpha: Float,
) {
    val u = cache.u
    val pose = cache.pose
    scale(u, u, pivot = Offset.Zero) {
        drawCapsuleShell(cache)

        val cx = cache.w / 2f
        val cy = layout.centreY(pose.carrier)
        if (pillAlpha > 0.01f) {
            withTransform({
                translate(left = cx, top = cy)
                scale(1f, pose.stretch, pivot = Offset.Zero)
            }) {
                drawPath(cache.pillPath, cache.lightBodyBrush, alpha = pillAlpha)
                drawPath(cache.pillPath, cache.lightGlazeBrush, alpha = pillAlpha)
                drawPath(cache.pillPath, cache.pillDimColor.copy(alpha = 0.32f * pillAlpha))
                if (pillAlpha > 0.5f) {
                    drawIntoCanvas { canvas ->
                        val nc = canvas.nativeCanvas
                        nc.save()
                        nc.clipOutPath(cache.pillAndroidPath)
                        nc.drawRoundRect(
                            cache.pillLeft,
                            cache.pillTop + 4f,
                            cache.pillRight,
                            cache.pillBottom + 4f,
                            22f,
                            22f,
                            cache.pillDropShadowPaint,
                        )
                        nc.restore()
                    }
                }
                drawPath(cache.pillPath, cache.pillFillBrush, alpha = pillAlpha)
                if (pillAlpha > 0.65f) {
                    drawCachedInnerShadow(cache.pillAndroidPath, cache.pillInnerRing, -1f, cache.pillInnerDarkPaint)
                    drawCachedInnerShadow(cache.pillAndroidPath, cache.pillInnerRing, 1f, cache.pillInnerLightPaint)
                }
                drawRoundRect(
                    cache.pillRimBrush,
                    topLeft = cache.pillRimTopLeft,
                    size = cache.pillRimSize,
                    cornerRadius = cache.pillRimCorner,
                    style = cache.pillRimStroke,
                    alpha = pillAlpha,
                )
            }
        }

        glyphs.indices.forEach { i ->
            val s = pose.lift[i]
            val slotY = layout.centreY(i.toFloat())
            val color = lerp(Glass.Rest, Glass.Mint, s)
            val iconTop = slotY - Glass.ICON / 2f - 6f * s
            translate(cx - Glass.ICON / 2f, iconTop) {
                val strokes = tabs[i].glyph.strokes
                val settles = if (i == landed && settling > 0f) Settles[tabs[i].glyph] else null
                strokes.forEachIndexed { k, stroke ->
                    val m = settles?.getOrNull(k)
                    val style = strokeStyles[i][k]
                    if (m != null) {
                        val pivot = stroke.box.center
                        withTransform({
                            translate(m.shiftX?.at(settling) ?: 0f, m.shiftY?.at(settling) ?: 0f)
                            rotate(Math.toDegrees((m.rotate?.at(settling) ?: 0f).toDouble()).toFloat(), pivot)
                            scale(m.scaleX?.at(settling) ?: 1f, m.scaleY?.at(settling) ?: 1f, pivot)
                        }) {
                            drawPath(glyphs[i][k], color, style = style)
                        }
                    } else {
                        drawPath(glyphs[i][k], color, style = style)
                    }
                }
            }
            if (s > 0.003f) {
                val text = labels[i]
                scale(1f / u, 1f / u, pivot = Offset.Zero) {
                    drawText(
                        text,
                        topLeft = Offset((cx * u) - text.size.width / 2f, (slotY + 6f) * u),
                        alpha = s,
                    )
                }
            }
        }
    }
}
