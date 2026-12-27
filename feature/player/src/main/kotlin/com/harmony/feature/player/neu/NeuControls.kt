package com.harmony.feature.player.neu

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Paint as AndroidPaint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.harmony.core.ui.component.Artwork
import com.harmony.core.ui.component.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Space Grotesk at [size] for general Now Playing UI copy (artist, header label, controls, dock). */
internal fun interStyle(size: Float, weight: FontWeight, color: Color, tracking: TextUnit = TextUnit.Unspecified) = TextStyle(
    fontFamily = SpaceGrotesk,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = (size * 1.3f).sp,
    letterSpacing = tracking,
    color = color,
)

/** Space Grotesk with optional tabular numerals. */
internal fun spaceStyle(
    size: Float,
    weight: FontWeight,
    color: Color,
    tracking: TextUnit = TextUnit.Unspecified,
    tabular: Boolean = false,
) = TextStyle(
    fontFamily = SpaceGrotesk,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = (size * 1.3f).sp,
    letterSpacing = tracking,
    color = color,
    fontFeatureSettings = if (tabular) "tnum" else null,
)

/** Grenze Gotisch for Now Playing song title and album name. */
internal fun gotischStyle(
    size: Float,
    weight: FontWeight,
    color: Color,
    tracking: TextUnit = 0.2.sp,
) = TextStyle(
    fontFamily = GrenzeGotisch,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = (size * 1.15f).sp,
    letterSpacing = tracking,
    color = color,
)

/** Edu VIC WA NT Hand Regular 400 for audio quality pill and spec values. */
internal fun eduHandStyle(
    size: Float,
    color: Color,
    tracking: TextUnit = 0.25.sp,
) = TextStyle(
    fontFamily = EduHand,
    fontWeight = FontWeight.Normal,
    fontSize = size.sp,
    lineHeight = (size * 1.25f).sp,
    letterSpacing = tracking,
    color = color,
)

/** Space Grotesk micro-label styling at [size]. */
internal fun plexStyle(size: Float, color: Color, tracking: TextUnit = TextUnit.Unspecified) = TextStyle(
    fontFamily = SpaceGrotesk,
    fontWeight = FontWeight.Medium,
    fontSize = size.sp,
    lineHeight = (size * 1.3f).sp,
    letterSpacing = tracking,
    color = color,
)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/** A flat surface with its 1 dp edge inside, kept for subtle dividers and compatibility. */
internal fun Modifier.neuKey(fill: Color, line: Color, radius: Dp): Modifier =
    background(fill, RoundedCornerShape(radius)).border(1.dp, line, RoundedCornerShape(radius))

/**
 * A 2.5D sculpted audio-hardware key surface: soft elevation shadow (reduces
 * as [press] goes 0→1), optional ambient [glowColor] halo when [active] > 0,
 * directional vertical surface shading, and a beveled top-lit rim.
 */
internal fun Modifier.neuSculptedKey(
    palette: NeuPalette,
    radius: Dp,
    press: Float = 0f,
    active: Float = 0f,
    glowColor: Color = palette.accent,
    recessed: Boolean = false,
    fillOverride: Color? = null,
    borderBrushOverride: Brush? = null,
): Modifier {
    val shape = RoundedCornerShape(radius)
    val lift = (1f - press).coerceIn(0f, 1f)
    val topColor = when {
        recessed -> lerp(palette.wellFill, lerp(palette.pressed, palette.wellFill, 0.3f), active)
        fillOverride != null -> lerp(fillOverride, palette.pressed, press)
        else -> lerp(lerp(palette.surfaceTop, palette.pressed, active * 0.45f), palette.pressed, press)
    }
    val bottomColor = when {
        recessed -> lerp(lerp(palette.surface, palette.wellFill, 0.45f), lerp(palette.pressed, palette.surface, 0.2f), active)
        fillOverride != null -> lerp(fillOverride, lerp(palette.surfaceBottom, palette.pressed, 0.6f), press * 0.7f + 0.15f)
        else -> lerp(lerp(palette.surfaceBottom, lerp(palette.pressed, palette.surfaceBottom, 0.35f), active * 0.55f), lerp(palette.pressed, palette.wellFill, 0.25f), press)
    }
    val rimTop = when {
        recessed -> lerp(palette.rimShadow, glowColor.copy(alpha = 0.55f), active)
        else -> lerp(palette.rimHighlight, glowColor.copy(alpha = 0.55f), max(active, press * 0.6f))
    }
    val rimMid = lerp(palette.line, glowColor.copy(alpha = 0.35f), active * 0.8f)
    val rimBottom = when {
        recessed -> lerp(palette.rimHighlight.copy(alpha = if (palette.dark) 0.12f else 0.72f), glowColor.copy(alpha = 0.35f), active)
        else -> lerp(palette.rimShadow, glowColor.copy(alpha = 0.35f), active * 0.5f)
    }
    val rimBrush = borderBrushOverride ?: Brush.verticalGradient(listOf(rimTop, rimMid, rimBottom))
    return this
        .drawBehind {
            val rPx = radius.toPx()
            if (active > 0.01f) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val glowRadius = max(size.width, size.height) * 0.88f
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to glowColor.copy(alpha = 0.24f * active),
                        0.55f to glowColor.copy(alpha = 0.11f * active),
                        1f to Color.Transparent,
                        center = c,
                        radius = glowRadius,
                    ),
                    radius = glowRadius,
                    center = c,
                )
            }
            if (!recessed && lift > 0.02f) {
                val dropLayers = 5
                val baseAlpha = palette.keyShadow.alpha * lift
                for (i in 1..dropLayers) {
                    val t = i.toFloat() / dropLayers
                    val dy = (t * 4.5f * lift).dp.toPx()
                    val spread = (t * 2.2f * lift).dp.toPx()
                    drawRoundRect(
                        color = palette.keyShadow.copy(alpha = baseAlpha * 0.42f * (1f - t * 0.65f)),
                        topLeft = Offset(-spread, dy),
                        size = Size(size.width + spread * 2f, size.height + spread * 0.7f),
                        cornerRadius = CornerRadius(rPx + spread),
                    )
                }
            }
        }
        .background(Brush.verticalGradient(listOf(topColor, bottomColor)), shape)
        .border(1.dp, rimBrush, shape)
}

// ---------------------------------------------------------------------------
// Keys
// ---------------------------------------------------------------------------

/**
 * A 2.5D sculpted key that dips and softly compresses when pressed (back,
 * previous, next, more, favourite, the mix button).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NeuPressButton(
    onClick: () -> Unit,
    contentDescription: String,
    width: Dp,
    height: Dp,
    radius: Dp,
    palette: NeuPalette,
    modifier: Modifier = Modifier,
    timing: PressTiming = PressTiming.Standard,
    sink: Dp = 1.5.dp,
    pressedShiftX: Dp = 0.dp,
    pressedAlpha: Float = 1f,
    fill: Color = palette.surface,
    line: Color = palette.line,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    /** How much of the pressed look shows (0 hides it: previous while it replays). */
    pressLook: Float = 1f,
    /** Holds the key at this much pressed (previews and the Figma comparison). */
    pressedOverride: Float? = null,
    /** Optional 0..1 active halo (e.g. favorited or replay mode). */
    activeGlow: Float = 0f,
    glowColor: Color = palette.accent,
    content: @Composable (pressed: Float) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val p = (pressedOverride ?: pressProgress(source, timing)) * pressLook
    val customFill = if (fill == palette.surface) null else fill
    val customBorder = if (line == palette.line) null else Brush.verticalGradient(listOf(line, line))
    Box(
        modifier
            .size(width, height)
            .graphicsLayer {
                translationY = sink.toPx() * p
                val s = 1f - 0.03f * p
                scaleX = s
                scaleY = s
            }
            .neuSculptedKey(
                palette = palette,
                radius = radius,
                press = p,
                active = activeGlow,
                glowColor = glowColor,
                fillOverride = customFill,
                borderBrushOverride = customBorder,
            )
            .combinedClickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClickLabel = onClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.graphicsLayer {
                translationX = pressedShiftX.toPx() * p
                alpha = lerp(1f, pressedAlpha, p)
            },
        ) { content(p) }
    }
}

/**
 * Shuffle and repeat (44 × 42 dp sculpted squircle key): Off is a raised
 * top-lit hardware key; On recesses softly into an accent-tinted well with a
 * glowing LED indicator bar underneath.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NeuToggleButton(
    on: Boolean,
    glyph: NeuGlyph,
    contentDescription: String,
    palette: NeuPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dot: Color = palette.accent,
    onLongClick: (() -> Unit)? = null,
    /** A small mark at the glyph's corner, e.g. "1" for repeat one. */
    badge: String? = null,
    /** A miniature glyph badge at the top-right corner, e.g. spark for Smart Shuffle. */
    badgeGlyph: NeuGlyph? = null,
    width: Dp = 44.dp,
    height: Dp = 42.dp,
    radius: Dp = 15.dp,
) {
    val p = stateProgress(on, "toggle-$glyph")
    Box(
        modifier
            .size(width, height)
            .graphicsLayer {
                translationY = 1.dp.toPx() * p
                val s = 1f - 0.02f * p
                scaleX = s
                scaleY = s
            }
            .neuSculptedKey(
                palette = palette,
                radius = radius,
                press = p * 0.65f,
                active = p,
                glowColor = dot,
                recessed = p > 0.5f,
            )
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .clearAndSetSemantics { this.contentDescription = contentDescription; role = Role.Button },
    ) {
        NeuIcon(
            glyph,
            lerp(palette.ink, palette.accent, p),
            Modifier.align(Alignment.Center).offset(y = (-2).dp),
            size = 18.dp,
        )
        // LED indicator bar with soft halo when on.
        if (p > 0.02f) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 4.dp)
                    .size(16.dp, 5.dp)
                    .graphicsLayer { alpha = p * 0.45f }
                    .background(dot, RoundedCornerShape(3.dp)),
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 5.dp)
                .size(11.dp, 2.5.dp)
                .graphicsLayer { alpha = p }
                .background(dot, RoundedCornerShape(1.5.dp)),
        )
        if (badge != null) {
            Text(
                badge,
                style = interStyle(7.5f, FontWeight.Bold, palette.accent),
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 5.dp).graphicsLayer { alpha = p },
            )
        } else if (badgeGlyph != null) {
            NeuIcon(
                badgeGlyph,
                palette.accent,
                Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp).graphicsLayer { alpha = p },
                size = 8.5.dp,
            )
        }
    }
}

/**
 * Strict AGSL shader blending the resting 2.5D teal-to-gold gradient into a
 * high-definition jewel-emerald liquid-marble swirl with fine folded silk
 * striations and optical cabochon lens shading while music is playing.
 * Uses pure float/float2/float3 arithmetic so Android 13+ SkSL compiles cleanly.
 */
private const val LIQUID_MARBLE_AGSL = """
uniform float2 uResolution;
uniform float uTime;
uniform float uPlayMix;

float fractF(float x) {
    return x - floor(x);
}

float3 restingGradient(float t) {
    float3 c0 = float3(0.059, 0.749, 0.635); // #0FBFA2 aqua-teal
    float3 c1 = float3(0.169, 0.780, 0.557); // #2BC78E emerald-mint
    float3 c2 = float3(0.431, 0.808, 0.420); // #6ECE6B spring green
    float3 c3 = float3(0.737, 0.886, 0.267); // #BCE244 lime
    float3 c4 = float3(0.925, 0.816, 0.173); // #ECD02C warm gold
    if (t < 0.28) return mix(c0, c1, t / 0.28);
    if (t < 0.56) return mix(c1, c2, (t - 0.28) / 0.28);
    if (t < 0.82) return mix(c2, c3, (t - 0.56) / 0.26);
    return mix(c3, c4, (t - 0.82) / 0.18);
}

float3 marblePalette(float v, float silk) {
    float3 deep    = float3(0.024, 0.245, 0.184); // #063E2F deep jewel forest-jade
    float3 jade    = float3(0.055, 0.655, 0.533); // #0EA788 rich sea-jade
    float3 teal    = float3(0.110, 0.816, 0.635); // #1CD0A2 vibrant aqua-mint
    float3 emerald = float3(0.220, 0.875, 0.467); // #38DF77 luminous emerald
    float3 lime    = float3(0.612, 0.906, 0.282); // #9CE748 crisp spring lime
    float3 gold    = float3(0.945, 0.890, 0.243); // #F1E33E sunlit yellow-gold
    float3 cream   = float3(0.933, 1.000, 0.961); // #EEFFF5 razor-fine mint-pearl veins

    float s = fractF(v);
    float3 col;
    if (s < 0.17) {
        col = mix(deep, jade, s / 0.17);
    } else if (s < 0.34) {
        col = mix(jade, teal, (s - 0.17) / 0.17);
    } else if (s < 0.52) {
        col = mix(teal, emerald, (s - 0.34) / 0.18);
    } else if (s < 0.70) {
        col = mix(emerald, lime, (s - 0.52) / 0.18);
    } else if (s < 0.86) {
        col = mix(lime, gold, (s - 0.70) / 0.16);
    } else {
        col = mix(gold, deep, (s - 0.86) / 0.14);
    }
    return mix(col, cream, clamp(silk * 0.68, 0.0, 1.0));
}

half4 main(float2 fragCoord) {
    float2 safeRes = float2(max(uResolution.x, 1.0), max(uResolution.y, 1.0));
    float2 p = (fragCoord / safeRes) * 2.0 - float2(1.0, 1.0);

    // Image 1 resting diagonal teal -> emerald -> lime -> gold gradient.
    float gradT = clamp((p.x - p.y) * 0.36 + 0.5, 0.0, 1.0);
    float3 baseCol = restingGradient(gradT);

    float mixAmt = smoothstep(0.0, 1.0, uPlayMix);
    float3 col = baseCol;

    if (mixAmt > 0.004) {
        float t = uTime * 0.40;
        // Flowing diagonal marble grain.
        float2 uv = float2(
            p.x * 0.90 + p.y * 0.43,
            -p.x * 0.43 + p.y * 0.90
        ) * 1.48;

        // 3-stage smooth trigonometric fluid domain warping.
        float2 q = uv;
        q.x += 0.64 * sin(uv.y * 2.30 + t * 1.12) + 0.24 * cos(uv.x * 3.05 - t * 0.84);
        q.y += 0.60 * cos(uv.x * 2.10 - t * 0.92) + 0.26 * sin(uv.y * 2.80 + t * 1.22);

        float2 r = q;
        r.x += 0.48 * sin(q.y * 3.55 - t * 1.32 + q.x * 1.38);
        r.y += 0.45 * cos(q.x * 3.20 + t * 1.08 - q.y * 1.56);

        float2 w = r;
        w.x += 0.21 * cos(r.y * 5.60 + t * 1.52);
        w.y += 0.21 * sin(r.x * 5.30 - t * 1.38);

        float wave = 0.50 * sin(w.x * 2.15 + w.y * 1.60 + t * 0.64)
                   + 0.28 * cos(w.y * 3.25 - r.x * 1.72 - t * 0.80)
                   + 0.16 * sin((w.x - w.y) * 4.30 + t * 1.08);
        float fineFold = 0.09 * sin((w.x * 1.70 + w.y * 2.10) * 3.40 - t * 1.50);

        float flowBand = wave * 0.56 + fineFold + r.y * 0.24 + q.x * 0.14 + t * 0.11;
        float silkBase1 = max(abs(sin(flowBand * 12.56637 + w.x * 1.45)), 0.0001);
        float silkBase2 = max(abs(cos((flowBand + 0.14) * 18.84955 - w.y * 1.25)), 0.0001);
        float silk1 = pow(silkBase1, 14.0);
        float silk2 = pow(silkBase2, 18.0);
        float silk = clamp(silk1 + silk2 * 0.58, 0.0, 1.0);
        float3 marbleCol = marblePalette(flowBand, silk);

        // Luminous filament highlight + optical valley contrast pocket for crisp Pause bars.
        marbleCol += float3(0.06, 0.14, 0.08) * silk1;
        float rLen = clamp(length(p), 0.0, 1.0);
        float centerPocket = 1.0 - smoothstep(0.0, 0.68, rLen);
        marbleCol = mix(marbleCol, marbleCol * float3(0.70, 0.82, 0.74), centerPocket * 0.30);

        // Optical cabochon inner depth ring around r = 0.82..0.98.
        float innerDepth = smoothstep(0.80, 0.99, rLen);
        marbleCol *= (1.0 - innerDepth * 0.18);

        col = mix(baseCol, clamp(marbleCol, float3(0.0, 0.0, 0.0), float3(1.0, 1.0, 1.0)), mixAmt);
    }

    // Optical cabochon glass shading & top-left highlight.
    float dist = clamp(length(p), 0.0, 1.0);
    float fresnel = pow(max(dist, 0.0001), 3.4);
    float specDist = length(p - float2(-0.34, -0.40));
    float spec = pow(max(1.0 - clamp(specDist * 0.98, 0.0, 1.0), 0.0001), 2.8);
    float bottomShade = clamp((p.y - p.x * 0.35) * 0.42 + 0.06, 0.0, 1.0);

    col += float3(1.0, 1.0, 1.0) * (spec * (0.09 + 0.15 * mixAmt));
    col *= (1.0 - bottomShade * (0.06 - 0.02 * mixAmt));

    float3 restRim = float3(0.95, 0.99, 0.76);
    float3 playRim = mix(
        float3(0.30, 0.98, 0.78),
        float3(0.95, 1.00, 0.56),
        0.5 + 0.5 * sin(uTime * 1.3 + p.x * 1.8)
    );
    col = mix(col, mix(restRim, playRim, mixAmt), fresnel * (0.07 + 0.28 * mixAmt));

    col = clamp(col, float3(0.0, 0.0, 0.0), float3(1.0, 1.0, 1.0));
    return half4(half(col.x), half(col.y), half(col.z), half(1.0));
}
"""

/**
 * Play / pause standalone 2.5D HD disc actuator (78 dp disc centered in 88 dp, or
 * 68 dp in 76 dp when [compact]): rendered on a single analytical high-DPI
 * Canvas (zero offscreen CircleShape clip softness) with a crisp 3D extruded
 * coin bevel, 45-degree directional shadow, jewel-emerald AGSL / native-pixel
 * BitmapShader liquid-marble waves, and machined 3D Play/Pause glyphs.
 */
@Composable
internal fun NeuPlayButton(
    look: Float,
    onClick: () -> Unit,
    contentDescription: String,
    palette: NeuPalette,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    levelProvider: (() -> Float)? = null,
) {
    val outerSize = if (compact) 76.dp else 88.dp
    val holderSize = if (compact) 72.dp else 82.dp
    val discSize = if (compact) 68.dp else 78.dp
    val still = com.harmony.core.ui.theme.reducedMotion
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !still) 0.93f else 1f,
        animationSpec = if (still) {
            snap()
        } else if (pressed) {
            tween(durationMillis = 90)
        } else {
            spring(dampingRatio = 0.58f, stiffness = 460f)
        },
        label = "play-disc-press-scale",
    )

    // Non-zero seed so frame 1 and reduced-motion snapshots show rich liquid swirls.
    val currentLevelProvider by rememberUpdatedState(levelProvider)
    var fluidTime by remember { mutableFloatStateOf(1.85f) }
    var smoothEnergy by remember { mutableFloatStateOf(0f) }
    val isActive = look > 0.01f
    LaunchedEffect(isActive, still) {
        if (!isActive || still) {
            smoothEnergy = 0f
            return@LaunchedEffect
        }
        var lastNanos = 0L
        while (true) {
            val frameNanos = withFrameNanos { it }
            if (lastNanos != 0L) {
                val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                val rawLevel = (currentLevelProvider?.invoke() ?: 0f).coerceIn(0f, 1f)
                val rate = if (rawLevel > smoothEnergy) 12f else 4.5f
                smoothEnergy += (rawLevel - smoothEnergy) * min(1f, dt * rate)
                fluidTime += dt * (1f + 1.35f * smoothEnergy)
            }
            lastNanos = frameNanos
        }
    }

    val glowPulse = if (still) {
        0.92f
    } else {
        (0.78f + 0.18f * sin(fluidTime * 2.4f) + 0.24f * smoothEnergy).coerceIn(0.65f, 1.25f)
    }

    // Compiled once on API 33+; null on older APIs or if unsupported so HD BitmapShader fallback runs.
    val agslShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(LIQUID_MARBLE_AGSL) }.getOrNull()
        } else {
            null
        }
    }
    val shaderPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
    }
    val fallbackMarble = remember { LiquidMarbleBitmapBuffer() }

    // 3D top-right extruded bevel colors smoothly shifting from sunlit gold-lime to luminous green glass.
    val rimTopRight = lerp(Color(0xFFFBF37C), Color(0xFFFAFFAE), look)
    val rimMid = lerp(Color(0xFFB5E66C), Color(0xFF72F2A8), look)
    val rimBottomLeft = lerp(Color(0xFF2DD4B0), Color(0xFF22E6B8), look)

    Box(
        modifier
            .size(outerSize)
            .drawBehind {
                val c = Offset(size.width / 2f, size.height / 2f)
                val discRadius = (discSize / 2f).toPx()

                // Soft 2.5D floating floor cast shadow matching the resting disc silhouette.
                val shadowCenter = Offset(c.x, c.y + 6.5.dp.toPx())
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to Color.Black.copy(alpha = (if (palette.dark) 0.38f else 0.22f) * (1f - look * 0.25f)),
                        0.66f to Color.Black.copy(alpha = (if (palette.dark) 0.16f else 0.09f) * (1f - look * 0.25f)),
                        1f to Color.Transparent,
                        center = shadowCenter,
                        radius = discRadius * 1.00f,
                    ),
                    radius = discRadius * 1.00f,
                    center = shadowCenter,
                )

                // Multi-layered breathing luminous green outer glow while playing.
                if (look > 0.01f) {
                    val intensity = look * glowPulse
                    val cycle = (sin(fluidTime * 0.85f) + 1f) * 0.5f
                    val primaryBloom = lerp(Color(0xFF1EE8A0), Color(0xFF90EC54), cycle)
                    val secondaryBloom = lerp(Color(0xFFE6EE62), Color(0xFF0FAD7B), cycle)

                    // Wide ambient outer aura.
                    val wideR = size.width * (0.84f + 0.08f * smoothEnergy)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to primaryBloom.copy(alpha = (if (palette.dark) 0.50f else 0.36f) * intensity),
                            0.50f to secondaryBloom.copy(alpha = (if (palette.dark) 0.26f else 0.19f) * intensity),
                            1f to Color.Transparent,
                            center = c,
                            radius = wideR,
                        ),
                        radius = wideR,
                        center = c,
                    )

                    // Offset drifting secondary shimmer lobe.
                    val drift = Offset(
                        x = c.x + cos(fluidTime * 0.9f) * 8.dp.toPx(),
                        y = c.y + sin(fluidTime * 0.7f) * 7.dp.toPx(),
                    )
                    val lobeR = size.width * (0.58f + 0.05f * smoothEnergy)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Color(0xFFE8F068).copy(alpha = (if (palette.dark) 0.34f else 0.24f) * intensity),
                            0.56f to Color(0xFF28E49D).copy(alpha = (if (palette.dark) 0.18f else 0.12f) * intensity),
                            1f to Color.Transparent,
                            center = drift,
                            radius = lobeR,
                        ),
                        radius = lobeR,
                        center = drift,
                    )

                    // Crisp luminous corona hugging the disc perimeter without washing out the edge.
                    val coronaR = discRadius + 6.dp.toPx()
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Color.Transparent,
                            0.76f to lerp(Color(0xFF72FFD2), Color(0xFFF0FC88), cycle)
                                .copy(alpha = (if (palette.dark) 0.60f else 0.46f) * intensity),
                            0.90f to Color(0xFF1BD48B).copy(alpha = (if (palette.dark) 0.30f else 0.22f) * intensity),
                            1f to Color.Transparent,
                            center = c,
                            radius = coronaR,
                        ),
                        radius = coronaR,
                        center = c,
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Single unified clickable container with ZERO offscreen CircleShape clip layer.
        Box(
            Modifier
                .size(holderSize)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                    translationY = 1.dp.toPx() * look
                }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            // Passes 1–3: analytical HD 3D coin bevel, disc face (AGSL / HD BitmapShader), and cabochon glass rim.
            Canvas(Modifier.size(discSize)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val radius = size.minDimension / 2f

                // Pass 1: 3D extruded top-right coin bevel (density-accurate diagonal gradient + crisp rim).
                val bevelCenter = Offset(c.x + 1.5.dp.toPx(), c.y - 1.5.dp.toPx())
                val bevelRadius = radius - 0.6.dp.toPx()
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(rimBottomLeft, rimMid, rimTopRight),
                        start = Offset(0f, size.height),
                        end = Offset(size.width, 0f),
                    ),
                    radius = bevelRadius,
                    center = bevelCenter,
                )
                drawCircle(
                    color = lerp(Color(0xFFE2D84C), Color(0xFF8CFFBD), look).copy(alpha = 0.55f),
                    radius = bevelRadius - 0.35.dp.toPx(),
                    center = bevelCenter,
                    style = Stroke(width = 0.7.dp.toPx()),
                )

                // Pass 2: Main front disc face.
                val faceCenter = Offset(c.x - 0.4.dp.toPx(), c.y + 0.4.dp.toPx())
                val faceRadius = radius - 0.8.dp.toPx()
                val faceDiameter = faceRadius * 2f

                val renderedAgsl = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslShader != null) {
                    runCatching {
                        agslShader.setFloatUniform("uResolution", faceDiameter, faceDiameter)
                        agslShader.setFloatUniform("uTime", fluidTime)
                        agslShader.setFloatUniform("uPlayMix", look.coerceIn(0f, 1f))
                        shaderPaint.shader = agslShader
                        shaderPaint.alpha = 255
                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            nc.save()
                            nc.translate(faceCenter.x - faceRadius, faceCenter.y - faceRadius)
                            nc.drawCircle(faceRadius, faceRadius, faceRadius, shaderPaint)
                            nc.restore()
                        }
                        true
                    }.getOrDefault(false)
                } else {
                    false
                }

                if (!renderedAgsl) {
                    // 5-stop smooth diagonal resting gradient (aqua-teal -> emerald-mint -> spring green -> lime -> warm gold).
                    drawCircle(
                        brush = Brush.linearGradient(
                            0.00f to Color(0xFF0FBFA2),
                            0.28f to Color(0xFF2BC78E),
                            0.56f to Color(0xFF6ECE6B),
                            0.82f to Color(0xFFBCE244),
                            1.00f to Color(0xFFECD02C),
                            start = Offset(faceCenter.x - faceRadius, faceCenter.y + faceRadius),
                            end = Offset(faceCenter.x + faceRadius, faceCenter.y - faceRadius),
                        ),
                        radius = faceRadius,
                        center = faceCenter,
                    )
                    // Clean top-right warm satin sheen (no milky center fog).
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Color(0xFFFFFCE0).copy(alpha = 0.22f * (1f - look * 0.65f)),
                            0.62f to Color.Transparent,
                            center = Offset(faceCenter.x + faceRadius * 0.42f, faceCenter.y - faceRadius * 0.42f),
                            radius = faceRadius * 0.85f,
                        ),
                        radius = faceRadius,
                        center = faceCenter,
                    )
                    // Subtle bottom-left deep teal contour for crisp 2.5D curvature.
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to Color(0xFF056B5B).copy(alpha = 0.16f * (1f - look * 0.65f)),
                            0.68f to Color.Transparent,
                            center = Offset(faceCenter.x - faceRadius * 0.46f, faceCenter.y + faceRadius * 0.48f),
                            radius = faceRadius * 0.82f,
                        ),
                        radius = faceRadius,
                        center = faceCenter,
                    )
                    if (look > 0.004f) {
                        fallbackMarble.drawInto(
                            drawScope = this,
                            center = faceCenter,
                            radius = faceRadius,
                            time = fluidTime,
                            mix = look.coerceIn(0f, 1f),
                            paint = shaderPaint,
                        )
                    }
                }

                // Pass 3: HD watch-crystal cabochon rim & glass specular highlights (drawn over BOTH AGSL and fallback).
                val restAlpha = (1f - look).coerceIn(0f, 1f)
                if (restAlpha > 0.01f) {
                    // Crisp machined crease separating the front face from the 3D top-right coin thickness.
                    drawCircle(
                        brush = Brush.linearGradient(
                            0.00f to Color(0xFF087A66).copy(alpha = 0.32f * restAlpha),
                            0.46f to Color.Transparent,
                            0.72f to Color.Transparent,
                            1.00f to Color(0xFFFFFDE6).copy(alpha = 0.72f * restAlpha),
                            start = Offset(faceCenter.x - faceRadius, faceCenter.y + faceRadius),
                            end = Offset(faceCenter.x + faceRadius, faceCenter.y - faceRadius),
                        ),
                        radius = faceRadius - 0.45.dp.toPx(),
                        center = faceCenter,
                        style = Stroke(width = 0.9.dp.toPx()),
                    )
                }

                if (look > 0.01f) {
                    val playAlpha = look.coerceIn(0f, 1f)
                    // Inner optical depth ring for real 3D glass lens thickness.
                    drawCircle(
                        color = Color(0xFF042B1F).copy(alpha = 0.28f * playAlpha),
                        radius = faceRadius - 1.4.dp.toPx(),
                        center = faceCenter,
                        style = Stroke(width = 2.2.dp.toPx()),
                    )
                    // Crisp upper-left curved glass reflection arc.
                    val arcInset = 3.8.dp.toPx()
                    val arcR = faceRadius - arcInset
                    drawArc(
                        color = Color.White.copy(alpha = 0.38f * playAlpha),
                        startAngle = 198f,
                        sweepAngle = 105f,
                        useCenter = false,
                        topLeft = Offset(faceCenter.x - arcR, faceCenter.y - arcR),
                        size = Size(arcR * 2f, arcR * 2f),
                        style = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round),
                    )
                    // Razor-sharp outer jewel bezel stroke keeping the perimeter tack-sharp.
                    val rimPhase = (sin(fluidTime * 1.4f) + 1f) * 0.5f
                    drawCircle(
                        brush = Brush.sweepGradient(
                            0.00f to Color(0xFF85FFD6).copy(alpha = 0.86f * playAlpha),
                            0.28f to Color(0xFFC4FA78).copy(alpha = 0.90f * playAlpha),
                            0.55f to lerp(Color(0xFFFAFF9E), Color(0xFFEAF97A), rimPhase).copy(alpha = 0.94f * playAlpha),
                            0.80f to Color(0xFF2EE6A0).copy(alpha = 0.86f * playAlpha),
                            1.00f to Color(0xFF85FFD6).copy(alpha = 0.86f * playAlpha),
                            center = faceCenter,
                        ),
                        radius = faceRadius - 0.58.dp.toPx(),
                        center = faceCenter,
                        style = Stroke(width = 1.15.dp.toPx()),
                    )
                }
            }

            // Pass 4: HD 3D Play triangle (Image 1 sharp prism + 45-degree cast shadow).
            if (look < 0.99f) {
                Canvas(
                    Modifier
                        .size(discSize)
                        .graphicsLayer {
                            alpha = 1f - look
                            val s = 0.82f + 0.18f * (1f - look)
                            scaleX = s
                            scaleY = s
                            rotationZ = -18f * look
                            translationX = (-0.4).dp.toPx()
                            translationY = 0.4.dp.toPx()
                        },
                ) {
                    drawPlayTriangle3D()
                }
            }

            // Pass 5: HD 3D Pause bars (feathered forest shadow + subtle mint left rim + satin white).
            if (look > 0.01f) {
                Canvas(
                    Modifier
                        .size(discSize)
                        .graphicsLayer {
                            alpha = look
                            val s = 0.82f + 0.18f * look
                            scaleX = s
                            scaleY = s
                            rotationZ = 18f * (1f - look)
                            translationX = (-0.4).dp.toPx()
                            translationY = 0.4.dp.toPx()
                        },
                ) {
                    drawPauseBars3D()
                }
            }
        }
    }
}

/**
 * Dynamic native-pixel HD CPU domain-warped liquid-marble renderer (up to 224×224 px)
 * backed by a 1024-entry jewel-emerald-to-gold palette LUT and rendered analytically
 * via [BitmapShader] for zero clip softness on API 29–32 and software canvases.
 */
private class LiquidMarbleBitmapBuffer {
    private companion object {
        const val LUT_SIZE = 1024
        const val MAX_PX = 224
        const val MIN_PX = 96
    }

    private val lutR = FloatArray(LUT_SIZE)
    private val lutG = FloatArray(LUT_SIZE)
    private val lutB = FloatArray(LUT_SIZE)

    private var currentSize = 0
    private var pixels = IntArray(0)
    private var bitmap: Bitmap? = null
    private var bitmapShader: BitmapShader? = null
    private val shaderMatrix = AndroidMatrix()
    private var lastTime = Float.NaN
    private var lastMix = Float.NaN

    init {
        for (i in 0 until LUT_SIZE) {
            val s = i.toFloat() / LUT_SIZE.toFloat()
            when {
                s < 0.17f -> {
                    val k = s / 0.17f
                    lutR[i] = lerpF(0.024f, 0.055f, k)
                    lutG[i] = lerpF(0.245f, 0.655f, k)
                    lutB[i] = lerpF(0.184f, 0.533f, k)
                }
                s < 0.34f -> {
                    val k = (s - 0.17f) / 0.17f
                    lutR[i] = lerpF(0.055f, 0.110f, k)
                    lutG[i] = lerpF(0.655f, 0.816f, k)
                    lutB[i] = lerpF(0.533f, 0.635f, k)
                }
                s < 0.52f -> {
                    val k = (s - 0.34f) / 0.18f
                    lutR[i] = lerpF(0.110f, 0.220f, k)
                    lutG[i] = lerpF(0.816f, 0.875f, k)
                    lutB[i] = lerpF(0.635f, 0.467f, k)
                }
                s < 0.70f -> {
                    val k = (s - 0.52f) / 0.18f
                    lutR[i] = lerpF(0.220f, 0.612f, k)
                    lutG[i] = lerpF(0.875f, 0.906f, k)
                    lutB[i] = lerpF(0.467f, 0.282f, k)
                }
                s < 0.86f -> {
                    val k = (s - 0.70f) / 0.16f
                    lutR[i] = lerpF(0.612f, 0.945f, k)
                    lutG[i] = lerpF(0.906f, 0.890f, k)
                    lutB[i] = lerpF(0.282f, 0.243f, k)
                }
                else -> {
                    val k = (s - 0.86f) / 0.14f
                    lutR[i] = lerpF(0.945f, 0.024f, k)
                    lutG[i] = lerpF(0.890f, 0.245f, k)
                    lutB[i] = lerpF(0.243f, 0.184f, k)
                }
            }
        }
    }

    private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun fract(x: Float) = x - kotlin.math.floor(x)
    private fun clamp01(x: Float) = x.coerceIn(0f, 1f)
    private fun smoothstep01(x: Float): Float {
        val c = clamp01(x)
        return c * c * (3f - 2f * c)
    }

    private fun ensureSize(targetPx: Int) {
        if (targetPx == currentSize && bitmap != null && bitmapShader != null) return
        currentSize = targetPx
        pixels = IntArray(targetPx * targetPx)
        val bmp = Bitmap.createBitmap(targetPx, targetPx, Bitmap.Config.ARGB_8888)
        bitmap = bmp
        bitmapShader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        lastTime = Float.NaN
        lastMix = Float.NaN
    }

    private fun render(size: Int, time: Float, mix: Float) {
        val bmp = bitmap ?: return
        val t = time * 0.40f
        val inv = 2f / (size - 1).coerceAtLeast(1)
        val lutScale = LUT_SIZE.toFloat()

        var idx = 0
        for (py in 0 until size) {
            val ny = py * inv - 1f
            for (px in 0 until size) {
                val nx = px * inv - 1f
                val distSq = nx * nx + ny * ny
                if (distSq > 1.06f) {
                    pixels[idx++] = 0
                    continue
                }

                // Flowing diagonal marble grain matching LIQUID_MARBLE_AGSL.
                val uvx = (nx * 0.90f + ny * 0.43f) * 1.48f
                val uvy = (-nx * 0.43f + ny * 0.90f) * 1.48f

                // 3-stage smooth trigonometric fluid domain warping.
                val qx = uvx + 0.64f * sin(uvy * 2.30f + t * 1.12f) + 0.24f * cos(uvx * 3.05f - t * 0.84f)
                val qy = uvy + 0.60f * cos(uvx * 2.10f - t * 0.92f) + 0.26f * sin(uvy * 2.80f + t * 1.22f)

                val rx = qx + 0.48f * sin(qy * 3.55f - t * 1.32f + qx * 1.38f)
                val ry = qy + 0.45f * cos(qx * 3.20f + t * 1.08f - qy * 1.56f)

                val wx = rx + 0.21f * cos(ry * 5.60f + t * 1.52f)
                val wy = ry + 0.21f * sin(rx * 5.30f - t * 1.38f)

                val wave = 0.50f * sin(wx * 2.15f + wy * 1.60f + t * 0.64f) +
                    0.28f * cos(wy * 3.25f - rx * 1.72f - t * 0.80f) +
                    0.16f * sin((wx - wy) * 4.30f + t * 1.08f)
                val fineFold = 0.09f * sin((wx * 1.70f + wy * 2.10f) * 3.40f - t * 1.50f)

                val flowBand = wave * 0.56f + fineFold + ry * 0.24f + qx * 0.14f + t * 0.11f
                val lutIdx = (fract(flowBand) * lutScale).toInt().coerceIn(0, LUT_SIZE - 1)
                var r = lutR[lutIdx]
                var g = lutG[lutIdx]
                var b = lutB[lutIdx]

                // Two sharp high-exponent specular silk filaments (#EEFFF5).
                val sA = kotlin.math.abs(sin(flowBand * 12.56637f + wx * 1.45f))
                val sA2 = sA * sA
                val sA4 = sA2 * sA2
                val sA8 = sA4 * sA4
                val silk1 = sA8 * sA4 * sA2 // pow 14

                val sB = kotlin.math.abs(cos((flowBand + 0.14f) * 18.84955f - wy * 1.25f))
                val sB2 = sB * sB
                val sB4 = sB2 * sB2
                val sB8 = sB4 * sB4
                val silk2 = sB8 * sB8 * sB2 // pow 18

                val silk = clamp01(silk1 + silk2 * 0.58f)
                val silkMix = clamp01(silk * 0.68f)
                r = lerpF(r, 0.933f, silkMix) + 0.06f * silk1
                g = lerpF(g, 1.000f, silkMix) + 0.14f * silk1
                b = lerpF(b, 0.961f, silkMix) + 0.08f * silk1

                // Optical valley contrast pocket so white Pause bars pop.
                val dist = kotlin.math.sqrt(distSq).coerceIn(0f, 1f)
                val centerPocket = 1f - smoothstep01(dist / 0.68f)
                r *= (1f - centerPocket * 0.30f)
                g *= (1f - centerPocket * 0.18f)
                b *= (1f - centerPocket * 0.26f)

                // Subtle optical cabochon inner depth ring around r = 0.80..0.99.
                val innerDepth = smoothstep01((dist - 0.80f) / 0.19f)
                val depthMul = 1f - innerDepth * 0.18f
                r *= depthMul
                g *= depthMul
                b *= depthMul

                // Optical cabochon glass shading & top-left highlight.
                val specDx = nx + 0.34f
                val specDy = ny + 0.40f
                val specD = kotlin.math.sqrt(specDx * specDx + specDy * specDy)
                val specBase = clamp01(1f - specD * 0.98f)
                val spec = specBase * specBase * specBase * 0.24f
                r = clamp01(r + spec)
                g = clamp01(g + spec)
                b = clamp01(b + spec)

                val bottomShade = clamp01((ny - nx * 0.35f) * 0.42f + 0.06f)
                val shadeMul = 1f - bottomShade * 0.04f
                r *= shadeMul
                g *= shadeMul
                b *= shadeMul

                val fresnel = dist * dist * dist
                val rimMix = 0.5f + 0.5f * sin(time * 1.3f + nx * 1.8f)
                val rimR = lerpF(0.30f, 0.95f, rimMix)
                val rimG = lerpF(0.98f, 1.00f, rimMix)
                val rimB = lerpF(0.78f, 0.56f, rimMix)
                r = lerpF(r, rimR, fresnel * 0.35f)
                g = lerpF(g, rimG, fresnel * 0.35f)
                b = lerpF(b, rimB, fresnel * 0.35f)

                val ri = (clamp01(r) * 255f).roundToInt()
                val gi = (clamp01(g) * 255f).roundToInt()
                val bi = (clamp01(b) * 255f).roundToInt()
                pixels[idx++] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        lastTime = time
        lastMix = mix
    }

    fun drawInto(
        drawScope: DrawScope,
        center: Offset,
        radius: Float,
        time: Float,
        mix: Float,
        paint: AndroidPaint,
    ) {
        val diameter = radius * 2f
        val targetPx = min(diameter.roundToInt().coerceAtLeast(MIN_PX), MAX_PX)
        ensureSize(targetPx)
        if (lastTime != time || lastMix != mix) {
            render(targetPx, time, mix)
        }
        val shader = bitmapShader ?: return
        val scale = diameter / targetPx.toFloat()
        shaderMatrix.setScale(scale, scale)
        shaderMatrix.postTranslate(center.x - radius, center.y - radius)
        shader.setLocalMatrix(shaderMatrix)
        paint.shader = shader
        paint.alpha = (smoothstep01(mix) * 255f).roundToInt().coerceIn(0, 255)
        drawScope.drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawCircle(center.x, center.y, radius, paint)
        }
    }
}

/** Draws Image 1's precision-machined 3D Play prism with a silky 45-degree cast shadow. */
private fun DrawScope.drawPlayTriangle3D() {
    val scale = size.minDimension / 78.dp.toPx()
    val cx = size.width / 2f + (2.4f * scale).dp.toPx()
    val cy = size.height / 2f
    val halfW = (13.2f * scale).dp.toPx()
    val halfH = (15.4f * scale).dp.toPx()
    val corner = (0.45f * scale).dp.toPx()

    fun trianglePath(offsetX: Float, offsetY: Float): Path {
        val lx = cx - halfW + offsetX
        val rx = cx + halfW + offsetX
        val ty = cy - halfH + offsetY
        val by = cy + halfH + offsetY
        val midY = cy + offsetY

        val dx = rx - lx
        val dyTop = midY - ty
        val len = kotlin.math.sqrt(dx * dx + dyTop * dyTop).coerceAtLeast(1f)
        val ux = dx / len
        val uy = dyTop / len

        return Path().apply {
            moveTo(lx, ty + corner)
            quadraticTo(lx, ty, lx + ux * corner, ty + uy * corner)
            lineTo(rx - ux * corner, midY - uy * corner)
            quadraticTo(rx, midY, rx - ux * corner, midY + uy * corner)
            lineTo(lx + ux * corner, by - uy * corner)
            quadraticTo(lx, by, lx, by - corner)
            close()
        }
    }

    // Smooth 4-pass 45-degree directional studio cast shadow across the green-gold disc.
    val shadowColor = Color(0xFF0B4F39)
    val shadowPasses = listOf(
        Triple(5.5f, 6.5f, 0.025f),
        Triple(4.0f, 4.7f, 0.05f),
        Triple(2.6f, 3.0f, 0.08f),
        Triple(1.2f, 1.5f, 0.12f),
    )
    for ((sx, sy, a) in shadowPasses) {
        drawPath(
            path = trianglePath((sx * scale).dp.toPx(), (sy * scale).dp.toPx()),
            color = shadowColor.copy(alpha = a),
        )
    }

    // Crisp 3D left extrusion prism facet with vertical mint gradient.
    val facetShiftX = (-2.3f * scale).dp.toPx()
    drawPath(
        path = trianglePath(facetShiftX, 0f),
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFFD6FCEB), Color(0xFF96ECC8)),
            startY = cy - halfH,
            endY = cy + halfH,
        ),
    )
    // Subtle inner shadow seam right along the white triangle's left vertical edge.
    val leftEdgeX = cx - halfW
    drawLine(
        color = Color(0xFF0E694C).copy(alpha = 0.22f),
        start = Offset(leftEdgeX - (0.35f * scale).dp.toPx(), cy - halfH + corner),
        end = Offset(leftEdgeX - (0.35f * scale).dp.toPx(), cy + halfH - corner),
        strokeWidth = (0.5f * scale).dp.toPx(),
    )

    // Satin pearl white front triangle + crisp sub-pixel white stroke.
    val frontPath = trianglePath(0f, 0f)
    drawPath(
        path = frontPath,
        brush = Brush.verticalGradient(
            colors = listOf(Color.White, Color(0xFFF3FBF7)),
            startY = cy - halfH,
            endY = cy + halfH,
        ),
    )
    drawPath(
        path = frontPath,
        color = Color.White,
        style = Stroke(width = (0.55f * scale).dp.toPx()),
    )
}

/** Draws HD 3D satin white Pause bars with feathered forest shadow and subtle mint left prism rim. */
private fun DrawScope.drawPauseBars3D() {
    val scale = size.minDimension / 78.dp.toPx()
    val barW = (7.2f * scale).dp.toPx()
    val barH = (23.5f * scale).dp.toPx()
    val gap = (6.4f * scale).dp.toPx()
    val r = CornerRadius((3.2f * scale).dp.toPx(), (3.2f * scale).dp.toPx())
    val cx = size.width / 2f
    val cy = size.height / 2f
    val leftX = cx - gap / 2f - barW
    val rightX = cx + gap / 2f
    val topY = cy - barH / 2f
    val barSize = Size(barW, barH)

    // Smooth 4-pass Gaussian-like feathered drop shadow in deep forest emerald.
    val shadowColor = Color(0xFF031F16)
    val shadowPasses = listOf(
        Triple(3.8f, 2.8f, 0.09f),
        Triple(2.5f, 2.1f, 0.14f),
        Triple(1.5f, 1.5f, 0.21f),
        Triple(0.7f, 1.0f, 0.28f),
    )
    for ((padDp, oyDp, a) in shadowPasses) {
        val pad = (padDp * scale).dp.toPx()
        val oy = (oyDp * scale).dp.toPx()
        val sr = CornerRadius(r.x + pad, r.y + pad)
        val ss = Size(barW + pad * 2f, barH + pad * 2f)
        drawRoundRect(shadowColor.copy(alpha = a), Offset(leftX - pad, topY - pad + oy), ss, sr)
        drawRoundRect(shadowColor.copy(alpha = a), Offset(rightX - pad, topY - pad + oy), ss, sr)
    }

    // Subtle 3D left-edge mint prism rim tying Pause visually to the 3D Play triangle.
    val rimShift = (-1.2f * scale).dp.toPx()
    val rimColor = Color(0xFFC4F9E2).copy(alpha = 0.72f)
    drawRoundRect(rimColor, Offset(leftX + rimShift, topY), barSize, r)
    drawRoundRect(rimColor, Offset(rightX + rimShift, topY), barSize, r)

    // Satin white vertical gradient + crisp top-left specular border.
    val frontBrush = Brush.verticalGradient(
        colors = listOf(Color.White, Color(0xFFEEFBF4)),
        startY = topY,
        endY = topY + barH,
    )
    drawRoundRect(frontBrush, Offset(leftX, topY), barSize, r)
    drawRoundRect(frontBrush, Offset(rightX, topY), barSize, r)

    val borderStroke = Stroke(width = (0.6f * scale).dp.toPx())
    val borderBrush = Brush.linearGradient(
        colors = listOf(Color.White, Color(0xFFE5F7EE).copy(alpha = 0.65f)),
        start = Offset(leftX, topY),
        end = Offset(rightX + barW, topY + barH),
    )
    drawRoundRect(borderBrush, Offset(leftX, topY), barSize, r, style = borderStroke)
    drawRoundRect(borderBrush, Offset(rightX, topY), barSize, r, style = borderStroke)
}

/**
 * Previous (56 × 52 dp sculpted squircle). More than five seconds into a song
 * it shows the replay arrow ([replay] 1) with a subtle accent rim highlight.
 */
@Composable
internal fun NeuPreviousButton(
    replay: Float,
    onClick: () -> Unit,
    contentDescription: String,
    palette: NeuPalette,
    modifier: Modifier = Modifier,
    pressedOverride: Float? = null,
    width: Dp = 56.dp,
    height: Dp = 52.dp,
    radius: Dp = 19.dp,
) {
    NeuPressButton(
        onClick = onClick, contentDescription = contentDescription,
        width = width, height = height, radius = radius, palette = palette,
        timing = PressTiming.Skip,
        pressedShiftX = (-2.5).dp, pressedAlpha = 0.9f,
        pressLook = 1f - replay,
        pressedOverride = pressedOverride,
        activeGlow = (replay - 0.5f).coerceAtLeast(0f) * 0.9f,
        modifier = modifier,
    ) {
        Box(Modifier.size(23.dp)) {
            NeuIcon(NeuGlyph.Previous, palette.ink, Modifier.graphicsLayer { alpha = 1f - replay })
            NeuIcon(NeuGlyph.Replay, lerp(palette.ink, palette.accent, replay * 0.5f), Modifier.graphicsLayer { alpha = replay })
        }
    }
}

// ---------------------------------------------------------------------------
// Header
// ---------------------------------------------------------------------------

/** "NOW PLAYING FROM" over the album, between the back and more keys, over a hairline rule (76 dp). */
@Composable
internal fun NeuHeader(
    albumName: String?,
    outgoingAlbum: String?,
    settle: Float,
    palette: NeuPalette,
    onBack: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    trailing: @Composable () -> Unit = {},
    menu: @Composable () -> Unit = {},
) {
    val barHeight = if (compact) 52.dp else 76.dp
    val rowHeight = if (compact) 44.dp else 64.dp
    val btnSize = if (compact) 36.dp else 42.dp
    val btnRadius = if (compact) 12.dp else 14.dp
    Column(modifier.fillMaxWidth().height(barHeight)) {
        Row(
            Modifier.fillMaxWidth().height(rowHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NeuPressButton(
                onClick = onBack, contentDescription = "Back — collapse player",
                width = btnSize, height = btnSize, radius = btnRadius, palette = palette,
                pressedShiftX = (-2.5).dp,
            ) { NeuIcon(NeuGlyph.Back, palette.ink) }
            Column(
                Modifier.weight(1f).padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "NOW PLAYING FROM",
                    style = spaceStyle(9f, FontWeight.Medium, palette.muted, tracking = 0.85.sp),
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(if (compact) 2.dp else 4.dp))
                Box(contentAlignment = Alignment.Center) {
                    val style = gotischStyle(if (compact) 15f else 16.5f, FontWeight.SemiBold, palette.ink, tracking = 0.15.sp)
                    if (outgoingAlbum != null) {
                        Text(outgoingAlbum, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                            modifier = Modifier.graphicsLayer { alpha = 1f - settle })
                    }
                    Text(
                        albumName ?: "Nothing playing",
                        style = style,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.graphicsLayer { alpha = if (outgoingAlbum != null) settle else 1f },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                trailing()
                Box {
                    NeuPressButton(
                        onClick = onMore, contentDescription = "More options",
                        width = btnSize, height = btnSize, radius = btnRadius, palette = palette,
                        pressedAlpha = 0.6f,
                    ) { NeuIcon(NeuGlyph.More, palette.ink) }
                    menu()
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        0f to Color.Transparent,
                        0.16f to palette.line,
                        0.84f to palette.line,
                        1f to Color.Transparent,
                    ),
                ),
        )
        Spacer(Modifier.height(if (compact) 7.dp else 11.dp))
    }
}

/** Favourite: a 42 dp sculpted squircle key; fills with the accent and soft glow when favourited. */
@Composable
internal fun NeuFavoriteButton(
    isFavorite: Boolean,
    onToggle: () -> Unit,
    palette: NeuPalette,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    radius: Dp = 14.dp,
) {
    val p = stateProgress(isFavorite, "favorite")
    NeuPressButton(
        onClick = onToggle,
        contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites",
        width = size, height = size, radius = radius, palette = palette,
        activeGlow = p * 0.85f,
        modifier = modifier,
    ) { pressed ->
        val pop = 1f + 0.12f * p * (1f - pressed)
        Box(Modifier.graphicsLayer { scaleX = pop; scaleY = pop }) {
            NeuIcon(NeuGlyph.Heart, palette.ink, Modifier.graphicsLayer { alpha = 1f - p })
            NeuIcon(NeuGlyph.Heart, palette.accent, Modifier.graphicsLayer { alpha = p }, filled = true)
        }
    }
}

// ---------------------------------------------------------------------------
// The record
// ---------------------------------------------------------------------------

/** Balanced assembly proportions leaving clean right-side margin for the vinyl scrub arc and 21 ticks. */
internal const val ASSEMBLY_W = 356f
internal const val ASSEMBLY_H = 248f

/** The album section's own height reference. */
internal const val ALBUM_SECTION_H = 300f

/** The 2.5D rounded album sleeve and vinyl disc coordinates inside [ASSEMBLY_W] × [ASSEMBLY_H]. */
private const val SLEEVE_X = 10f
private const val SLEEVE_Y = 10f
private const val SLEEVE_SIZE = 228f
private const val RECORD_X = 116f
private const val RECORD_Y = 21f
private const val RECORD_D = 206f

/** Full-track right-side arc angles (radians): top (-74°) = 0%, bottom (+74°) = 100%. */
private const val ARC_START_DEG = -74f
private const val ARC_SWEEP_DEG = 148f
private const val ARC_START_RAD = (-74.0 * PI / 180.0).toFloat()
private const val ARC_SPAN_RAD = (148.0 * PI / 180.0).toFloat()

/** Steady hold duration on the exposed vinyl required to arm time scrubbing. */
private const val VINYL_HOLD_TO_SCRUB_MS = 700L

/** Short dead-zone before showing the charging arc so casual taps/swipes stay clean. */
private const val VINYL_HOLD_HINT_DELAY_MS = 120L

/**
 * The 2.5D album sleeve with the grooved vinyl peeking out behind it.
 * When [onScrub] and [onScrubFinished] are provided, holding steady on the
 * exposed right-side vinyl for 0.7 seconds ([VINYL_HOLD_TO_SCRUB_MS]) arms
 * full-track scrubbing (0% → 100%), blooming 21 radial tick marks, ephemeral
 * endpoint labels, a luminous thumb orb, dynamic spin inertia, real haptics,
 * and a floating Seek HUD pill. Quick taps and swipes anywhere pass straight
 * through to playback toggle / skip controls.
 */
@Composable
internal fun NeuRecord(
    artworkUri: String?,
    outgoingArt: String?,
    settle: Float,
    labelArt: String?,
    tuck: Float,
    spin: Float,
    gloss: Float,
    albumName: String?,
    palette: NeuPalette,
    modifier: Modifier = Modifier,
    tuckProvider: (() -> Float)? = null,
    spinProvider: (() -> Float)? = null,
    glossProvider: (() -> Float)? = null,
    settleProvider: (() -> Float)? = null,
    progress: Float = 0f,
    progressProvider: (() -> Float)? = null,
    durationMs: Long = 0L,
    onScrub: ((Float) -> Unit)? = null,
    onScrubFinished: ((Float) -> Unit)? = null,
    onScrubCancel: (() -> Unit)? = null,
    showVinylSeekHint: Boolean = false,
    onVinylScrubUsed: (() -> Unit)? = null,
) {
    val still = com.harmony.core.ui.theme.reducedMotion
    val haptics = LocalHapticFeedback.current
    val densityObj = LocalDensity.current

    val currentOnScrub by rememberUpdatedState(onScrub)
    val currentOnScrubFinished by rememberUpdatedState(onScrubFinished)
    val currentOnScrubCancel by rememberUpdatedState(onScrubCancel)
    val currentOnVinylScrubUsed by rememberUpdatedState(onVinylScrubUsed)
    val currentDurationMs by rememberUpdatedState(durationMs)
    val currentProgressProvider by rememberUpdatedState(progressProvider)
    val currentProgressValue by rememberUpdatedState(progress)

    var isHoldingVinyl by remember { mutableStateOf(false) }
    var holdProgress by remember { mutableFloatStateOf(0f) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubCancelling by remember { mutableStateOf(false) }
    var scrubTargetFraction by remember { mutableFloatStateOf(progress.coerceIn(0f, 1f)) }
    var scrubStartMs by remember { mutableLongStateOf(0L) }
    var lastDetentBucket by remember { mutableIntStateOf((progress.coerceIn(0f, 1f) * 20f).roundToInt()) }
    var scrubSpinOffset by remember { mutableFloatStateOf(0f) }
    var scrubVelocityDeg by remember { mutableFloatStateOf(0f) }
    var scrubAnim by remember { mutableFloatStateOf(0f) }
    var displayProgress by remember { mutableFloatStateOf(progress.coerceIn(0f, 1f)) }
    var hudVisible by remember { mutableStateOf(false) }

    // Smooth charging progress arc while holding the vinyl steady to arm scrubbing.
    LaunchedEffect(isHoldingVinyl, still) {
        if (!isHoldingVinyl) {
            holdProgress = 0f
            return@LaunchedEffect
        }
        if (still) {
            holdProgress = 1f
            return@LaunchedEffect
        }
        val startNs = withFrameNanos { it }
        val delayNs = VINYL_HOLD_HINT_DELAY_MS * 1_000_000L
        val rampNs = (VINYL_HOLD_TO_SCRUB_MS - VINYL_HOLD_HINT_DELAY_MS).coerceAtLeast(1L) * 1_000_000L
        while (true) {
            val nowNs = withFrameNanos { it }
            val elapsedNs = (nowNs - startNs).coerceAtLeast(0L)
            holdProgress = if (elapsedNs <= delayNs) {
                0f
            } else {
                ((elapsedNs - delayNs).toFloat() / rampNs.toFloat()).coerceIn(0f, 1f)
            }
            if (holdProgress >= 1f) break
        }
    }

    // Smooth release fade timer for the ephemeral Seek HUD.
    LaunchedEffect(isScrubbing) {
        if (isScrubbing) {
            hudVisible = true
        } else if (hudVisible) {
            delay(480L)
            hudVisible = false
        }
    }

    // Drive smooth scrub focus animation, elastic progress chase, and velvety spin inertia.
    LaunchedEffect(still, isScrubbing) {
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                val dt = if (lastNs == 0L) 0.016f else ((ns - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.08f)
                lastNs = ns
                val targetAnim = if (isScrubbing) 1f else 0f
                val targetP = if (isScrubbing) {
                    scrubTargetFraction
                } else {
                    (currentProgressProvider?.invoke() ?: currentProgressValue).coerceIn(0f, 1f)
                }
                if (still) {
                    scrubAnim = targetAnim
                    displayProgress = targetP
                    scrubVelocityDeg = 0f
                } else {
                    scrubAnim += (targetAnim - scrubAnim) * min(1f, dt * if (isScrubbing) 14f else 7.5f)
                    if (abs(targetAnim - scrubAnim) < 0.002f) scrubAnim = targetAnim

                    displayProgress += (targetP - displayProgress) * min(1f, dt * if (isScrubbing) 22f else 12f)
                    if (abs(targetP - displayProgress) < 0.0005f) displayProgress = targetP

                    if (!isScrubbing && abs(scrubVelocityDeg) > 0.6f) {
                        scrubSpinOffset = (scrubSpinOffset + scrubVelocityDeg * dt) % 360f
                        scrubVelocityDeg *= Math.pow(0.04, dt.toDouble()).toFloat()
                    } else if (!isScrubbing) {
                        scrubVelocityDeg = 0f
                    }
                }
            }
            if (!isScrubbing && scrubAnim <= 0.002f && abs(scrubVelocityDeg) <= 0.6f) break
        }
    }

    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val s = min(min(maxWidth.value / ASSEMBLY_W, maxHeight.value / ASSEMBLY_H), 1.12f).coerceAtLeast(0.1f)
        val sleeveCorner = (15f * s).dp
        val sleeveShape = RoundedCornerShape(sleeveCorner)
        val scrubEnabled = onScrub != null && onScrubFinished != null

        Box(Modifier.size((ASSEMBLY_W * s).dp, (ASSEMBLY_H * s).dp)) {
            // 2.5D vinyl disc emerging from the sleeve pocket.
            Box(
                Modifier
                    .offset((RECORD_X * s).dp, (RECORD_Y * s).dp)
                    .graphicsLayer {
                        val baseTuck = tuckProvider?.invoke() ?: tuck
                        val holdNudge = if (isScrubbing) 0f else 3.5f * holdProgress
                        translationX = (-TUCK_DP * baseTuck * (1f - scrubAnim) + 10f * scrubAnim + holdNudge) * s * density
                    }
                    .size((RECORD_D * s).dp)
                    .clearAndSetSemantics {},
            ) {
                // Blooming radial lavender aura around the disc while scrubbing.
                if (scrubAnim > 0.01f) {
                    val velNorm = (abs(scrubVelocityDeg) / 480f).coerceIn(0f, 1f)
                    Canvas(Modifier.fillMaxSize()) {
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val haloR = size.width * (0.58f + 0.05f * velNorm)
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to palette.accentGlow.copy(alpha = palette.accentGlow.alpha * 1.15f * scrubAnim),
                                0.7f to palette.accentGlow.copy(alpha = palette.accentGlow.alpha * 0.45f * scrubAnim),
                                1f to Color.Transparent,
                                center = c,
                                radius = haloR,
                            ),
                            radius = haloR,
                            center = c,
                        )
                    }
                }
                RecordDisc(s, palette)
                // The rotating face: anisotropic vinyl sheen, highlights, tactile index notch, and center label.
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            rotationZ = (spinProvider?.invoke() ?: spin) + scrubSpinOffset
                        },
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val velNorm = (abs(scrubVelocityDeg) / 480f).coerceIn(0f, 1f)
                        val sheen = 0.14f + 0.10f * (glossProvider?.invoke() ?: gloss) + 0.08f * velNorm
                        drawAnisotropicVinylSheen(sheen)
                        // Subtle tactile index notch so disc rotation speed is unmistakable.
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val r = size.width / 2f
                        drawLine(
                            color = palette.accent.copy(alpha = 0.55f + 0.45f * scrubAnim),
                            start = Offset(c.x, c.y - r * 0.94f),
                            end = Offset(c.x, c.y - r * 0.80f),
                            strokeWidth = 2.4f * s * density,
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            color = palette.accent.copy(alpha = 0.25f + 0.35f * scrubAnim),
                            start = Offset(c.x, c.y + r * 0.93f),
                            end = Offset(c.x, c.y + r * 0.84f),
                            strokeWidth = 1.8f * s * density,
                            cap = StrokeCap.Round,
                        )
                    }
                    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = glossProvider?.invoke() ?: gloss }) {
                        drawHighlights(s)
                    }
                    // Recessed contact shadow ring around the paper label.
                    val labelRingSize = 48f * s
                    val labelSize = 43f * s
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(labelRingSize.dp)
                            .background(
                                Brush.radialGradient(
                                    0f to Color.Black.copy(alpha = 0.55f),
                                    0.78f to Color.Black.copy(alpha = 0.3f),
                                    1f to Color.Transparent,
                                ),
                                CircleShape,
                            ),
                    )
                    Artwork(
                        artworkUri = labelArt,
                        contentDescription = null,
                        cornerRadius = (labelSize / 2f).dp,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(labelSize.dp)
                            .clip(CircleShape),
                    )
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(labelSize.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    0f to Color.White.copy(alpha = 0.18f),
                                    0.45f to Color.Transparent,
                                    1f to Color.Black.copy(alpha = 0.18f),
                                ),
                            )
                            .border((0.8f * s).dp, Color.White.copy(alpha = 0.24f), CircleShape),
                    )
                }
                // Stationary 3D beveled spindle bore.
                Canvas(Modifier.fillMaxSize()) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = 2.6f * s * density
                    drawCircle(Color(0xFF0E1012), r, c)
                    drawCircle(
                        Brush.linearGradient(
                            0f to Color.White.copy(alpha = 0.6f),
                            0.55f to Color.White.copy(alpha = 0.12f),
                            1f to Color.Black.copy(alpha = 0.45f),
                            start = Offset(c.x - r, c.y - r),
                            end = Offset(c.x + r, c.y + r),
                        ),
                        radius = r + 0.45f * s * density,
                        center = c,
                        style = Stroke(0.9f * s * density),
                    )
                }
                // Pocket cast shadow thrown by the sleeve's right edge onto the vinyl disc.
                Canvas(Modifier.fillMaxSize().clip(CircleShape)) {
                    val currentTuck = tuckProvider?.invoke() ?: tuck
                    val edgeX = ((SLEEVE_X + SLEEVE_SIZE - RECORD_X + TUCK_DP * currentTuck * (1f - scrubAnim) - 18f * scrubAnim) * s).dp.toPx()
                    val shadowWidth = (24f * s).dp.toPx()
                    val startX = edgeX - (2f * s).dp.toPx()
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Black.copy(alpha = if (palette.dark) 0.58f else 0.38f),
                            0.45f to Color.Black.copy(alpha = if (palette.dark) 0.24f else 0.14f),
                            1f to Color.Transparent,
                            startX = startX,
                            endX = startX + shadowWidth,
                        ),
                        topLeft = Offset(startX, 0f),
                        size = Size(shadowWidth, size.height),
                    )
                }
            }

            // Whisper-thin right-side progress arc at rest; blooms into 21 radial ticks + orb + endpoint times while scrubbing.
            val shownP = if (isScrubbing) displayProgress else (progressProvider?.invoke() ?: displayProgress).coerceIn(0f, 1f)
            val velNorm = (abs(scrubVelocityDeg) / 480f).coerceIn(0f, 1f)
            Canvas(Modifier.fillMaxSize().clearAndSetSemantics {}) {
                val baseTuck = tuckProvider?.invoke() ?: tuck
                val holdNudge = if (isScrubbing) 0f else 3.5f * holdProgress
                val discLeftPx = (RECORD_X * s * density) + (-TUCK_DP * baseTuck * (1f - scrubAnim) + 10f * scrubAnim + holdNudge) * s * density
                val discTopPx = RECORD_Y * s * density
                val discRPx = (RECORD_D / 2f) * s * density
                val c = Offset(discLeftPx + discRPx, discTopPx + discRPx)
                val arcR = discRPx + 8.5f * s * density
                val railColor = if (palette.dark) Color.White.copy(alpha = 0.11f) else Color.Black.copy(alpha = 0.10f)
                val arcRectTopLeft = Offset(c.x - arcR, c.y - arcR)
                val arcSize = Size(arcR * 2f, arcR * 2f)

                drawArc(
                    color = railColor,
                    startAngle = ARC_START_DEG,
                    sweepAngle = ARC_SWEEP_DEG,
                    useCenter = false,
                    topLeft = arcRectTopLeft,
                    size = arcSize,
                    style = Stroke(width = (2.1f + 2.2f * scrubAnim) * s * density, cap = StrokeCap.Round),
                )

                // 21 radial groove tick marks (every 5%) blooming outward during scrubbing.
                if (scrubAnim > 0.01f) {
                    for (i in 0..20) {
                        val frac = i / 20f
                        val a = ARC_START_RAD + ARC_SPAN_RAD * frac
                        val major = i % 5 == 0
                        val innerOff = 4.5f * s * density
                        val len = (if (major) 7.5f else 4.2f) * scrubAnim * s * density
                        val x1 = c.x + cos(a) * (arcR + innerOff)
                        val y1 = c.y + sin(a) * (arcR + innerOff)
                        val x2 = c.x + cos(a) * (arcR + innerOff + len)
                        val y2 = c.y + sin(a) * (arcR + innerOff + len)
                        val passed = frac <= shownP + 0.004f
                        val tickColor = if (passed) palette.accent else if (palette.dark) Color.White.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.22f)
                        drawLine(
                            color = tickColor.copy(alpha = tickColor.alpha * scrubAnim * (if (passed) 0.98f else 0.6f)),
                            start = Offset(x1, y1),
                            end = Offset(x2, y2),
                            strokeWidth = (if (major) 1.8f else 1.1f) * s * density,
                            cap = StrokeCap.Round,
                        )
                    }
                }

                // Subtle sage charging arc while holding steady to arm 1-second vinyl scrub.
                if (holdProgress > 0.01f && !isScrubbing) {
                    drawArc(
                        color = palette.accent.copy(alpha = 0.28f + 0.58f * holdProgress),
                        startAngle = ARC_START_DEG,
                        sweepAngle = ARC_SWEEP_DEG * holdProgress,
                        useCenter = false,
                        topLeft = arcRectTopLeft,
                        size = arcSize,
                        style = Stroke(width = (2.6f + 1.8f * holdProgress) * s * density, cap = StrokeCap.Round),
                    )
                }

                // Active accent glow trail & progress arc.
                val sweep = ARC_SWEEP_DEG * shownP
                if (scrubAnim > 0.04f && sweep > 0.1f) {
                    drawArc(
                        color = palette.accent.copy(alpha = 0.24f * scrubAnim + 0.10f * velNorm),
                        startAngle = ARC_START_DEG,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = arcRectTopLeft,
                        size = arcSize,
                        style = Stroke(width = (6.5f + 3.5f * scrubAnim + 2.5f * velNorm) * s * density, cap = StrokeCap.Round),
                    )
                }
                if (sweep > 0.1f) {
                    drawArc(
                        color = palette.accent,
                        startAngle = ARC_START_DEG,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = arcRectTopLeft,
                        size = arcSize,
                        style = Stroke(width = (2.4f + 2.1f * scrubAnim) * s * density, cap = StrokeCap.Round),
                    )
                }

                // Luminous dual-ring thumb orb tracking the exact scrub position along the arc.
                val endRad = ARC_START_RAD + ARC_SPAN_RAD * shownP
                val dotX = c.x + cos(endRad) * arcR
                val dotY = c.y + sin(endRad) * arcR
                val haloR = (4.8f + 6.5f * scrubAnim + 3.5f * velNorm + 4.0f * (if (isScrubbing) 0f else holdProgress)) * s * density
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to palette.accent.copy(alpha = (0.45f * scrubAnim + 0.35f * (if (isScrubbing) 0f else holdProgress) + 0.20f).coerceAtMost(1f)),
                        1f to Color.Transparent,
                        center = Offset(dotX, dotY),
                        radius = haloR,
                    ),
                    radius = haloR,
                    center = Offset(dotX, dotY),
                )
                drawCircle(
                    color = palette.accent,
                    radius = (3.0f + 2.5f * scrubAnim) * s * density,
                    center = Offset(dotX, dotY),
                )
                if (scrubAnim > 0.05f) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.92f * scrubAnim),
                        radius = (1.3f + 0.9f * scrubAnim) * s * density,
                        center = Offset(dotX, dotY),
                    )
                }

                // Ephemeral 0:00 and duration endpoint labels strictly while scrubbing.
                if (scrubAnim > 0.08f && durationMs > 0L) {
                    val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = palette.muted.copy(alpha = scrubAnim * 0.9f).toArgb()
                        textSize = 9.5f * s * density
                        textAlign = android.graphics.Paint.Align.CENTER
                        isFakeBoldText = true
                    }
                    val topA = ARC_START_RAD - 0.16f
                    val botA = ARC_START_RAD + ARC_SPAN_RAD + 0.16f
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(
                            "0:00",
                            c.x + cos(topA) * (arcR + 7f * s * density),
                            c.y + sin(topA) * (arcR + 7f * s * density),
                            labelPaint,
                        )
                        canvas.nativeCanvas.drawText(
                            formatDuration(durationMs),
                            c.x + cos(botA) * (arcR + 7f * s * density),
                            c.y + sin(botA) * (arcR + 7f * s * density) + 8f * s * density,
                            labelPaint,
                        )
                    }
                }
            }

            // 2.5D rounded album sleeve (NO vertical cardboard spine crease).
            Box(
                Modifier
                    .offset((SLEEVE_X * s).dp, (SLEEVE_Y * s).dp)
                    .size((SLEEVE_SIZE * s).dp)
                    .graphicsLayer {
                        val sc = 1f - 0.035f * scrubAnim
                        scaleX = sc
                        scaleY = sc
                        translationX = -8f * scrubAnim * s * density
                    }
                    .drawBehind {
                        val rPx = sleeveCorner.toPx()
                        val layers = 4
                        for (i in 1..layers) {
                            val dy = (i * 2.4f * s).dp.toPx()
                            val dx = (i * 0.6f * s).dp.toPx()
                            val spread = (i * 1.4f * s).dp.toPx()
                            drawRoundRect(
                                color = Color.Black.copy(alpha = (if (palette.dark) 0.16f else 0.065f) * (layers - i + 1) / layers),
                                topLeft = Offset(-spread + dx, dy),
                                size = Size(size.width + spread * 2f, size.height + spread * 1.3f),
                                cornerRadius = CornerRadius(rPx + spread),
                            )
                        }
                        drawRoundRect(
                            color = Color.Black.copy(alpha = if (palette.dark) 0.38f else 0.16f),
                            topLeft = Offset(0f, (2.5f * s).dp.toPx()),
                            size = Size(size.width, size.height),
                            cornerRadius = CornerRadius(rPx),
                        )
                    }
                    .clip(sleeveShape),
            ) {
                if (outgoingArt != null || (settleProvider == null && settle < 1f)) {
                    Artwork(
                        outgoingArt,
                        contentDescription = null,
                        cornerRadius = sleeveCorner,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Artwork(
                    artworkUri = artworkUri,
                    contentDescription = albumName?.let { "Album art for $it" },
                    cornerRadius = sleeveCorner,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        alpha = if (outgoingArt != null) (settleProvider?.invoke() ?: settle) else 1f
                    },
                )
                // Soft studio lighting wash (clean artwork, no spine crease).
                Canvas(Modifier.fillMaxSize()) {
                    drawRect(
                        brush = Brush.linearGradient(
                            0f to Color.White.copy(alpha = 0.12f),
                            0.38f to Color.Transparent,
                            0.72f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.14f),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height),
                        ),
                    )
                }
                // Soft beveled 2.5D edge rim.
                Box(
                    Modifier
                        .fillMaxSize()
                        .border(
                            width = (1.15f * s).dp,
                            brush = Brush.linearGradient(
                                0f to Color.White.copy(alpha = if (palette.dark) 0.30f else 0.56f),
                                0.35f to Color.White.copy(alpha = 0.10f),
                                0.72f to Color.Black.copy(alpha = 0.08f),
                                1f to Color.Black.copy(alpha = if (palette.dark) 0.42f else 0.22f),
                            ),
                            shape = sleeveShape,
                        ),
                )
            }

            // Dedicated right-side vinyl arc touch target: strictly disjoint from the album sleeve (x >= SLEEVE_X + SLEEVE_SIZE).
            if (scrubEnabled) {
                val vinylZoneUnits = ASSEMBLY_W - (SLEEVE_X + SLEEVE_SIZE)
                val zoneW = vinylZoneUnits * s
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(zoneW.dp)
                        .semantics {
                            contentDescription = "Playback position"
                            progressBarRangeInfo = ProgressBarRangeInfo(shownP, 0f..1f)
                            setProgress { target ->
                                val clamped = target.coerceIn(0f, 1f)
                                currentOnScrubFinished?.invoke(clamped)
                                true
                            }
                        }
                        .pointerInput(s, durationMs) {
                            val d = densityObj.density
                            val zoneLeftInAssemblyPx = (SLEEVE_X + SLEEVE_SIZE) * s * d
                            val discCenterY = (RECORD_Y + RECORD_D / 2f) * s * d

                            fun pointerToFraction(localPos: Offset): Float {
                                val discCenterX = (RECORD_X + RECORD_D / 2f + 10f * scrubAnim) * s * d
                                val ax = zoneLeftInAssemblyPx + localPos.x
                                val ay = localPos.y
                                val angle = atan2(ay - discCenterY, ax - discCenterX)
                                return ((angle - ARC_START_RAD) / ARC_SPAN_RAD).coerceIn(0f, 1f)
                            }

                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                // Phase 1: do NOT consume yet so quick taps and swipes starting on the
                                // vinyl pass cleanly through to ArtworkPager (play/pause or skip).
                                val holdSlopPx = max(viewConfiguration.touchSlop, 12f * d)
                                val holdStartPos = down.position
                                var lastPos = down.position
                                var remainingMs = VINYL_HOLD_TO_SCRUB_MS
                                var armed = false
                                var aborted = false

                                isHoldingVinyl = true
                                try {
                                    while (remainingMs > 0L) {
                                        val ev = withTimeoutOrNull(remainingMs) { awaitPointerEvent() }
                                        if (ev == null) {
                                            armed = true
                                            break
                                        }
                                        val ch = ev.changes.firstOrNull { it.id == down.id }
                                        if (ch == null || !ch.pressed || ch.isConsumed) {
                                            // A hold let go too early is not a tap: it must not play or pause.
                                            if (ch != null && ch.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) ch.consume()
                                            aborted = true
                                            break
                                        }
                                        lastPos = ch.position
                                        if ((ch.position - holdStartPos).getDistance() > holdSlopPx) {
                                            aborted = true
                                            break
                                        }
                                        val elapsed = (ch.uptimeMillis - down.uptimeMillis).coerceAtLeast(0L)
                                        remainingMs = (VINYL_HOLD_TO_SCRUB_MS - elapsed).coerceAtLeast(0L)
                                        if (remainingMs == 0L) {
                                            armed = true
                                            break
                                        }
                                    }
                                } finally {
                                    isHoldingVinyl = false
                                }
                                if (aborted || !armed) return@awaitEachGesture

                                // Phase 2: 1-second steady hold confirmed — arm full vinyl scrub.
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                val cancelThresholdX = -36f * s * d
                                val initialP = (currentProgressProvider?.invoke() ?: currentProgressValue).coerceIn(0f, 1f)
                                scrubStartMs = (initialP * currentDurationMs).toLong()
                                lastDetentBucket = (initialP * 20f).roundToInt()
                                scrubCancelling = false
                                isScrubbing = true

                                var latestP = pointerToFraction(lastPos)
                                val initDelta = latestP - initialP
                                scrubSpinOffset = (scrubSpinOffset + initDelta * 1080f) % 360f
                                scrubTargetFraction = latestP
                                currentOnScrub?.invoke(latestP)

                                var cancelled = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                    if (change == null || !change.pressed) {
                                        // Consume release so ArtworkPager's tap/drag handlers do not fire.
                                        change?.consume()
                                        break
                                    }
                                    change.consume()
                                    val nowCancelling = change.position.x < cancelThresholdX
                                    if (nowCancelling != scrubCancelling) {
                                        scrubCancelling = nowCancelling
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    if (nowCancelling) {
                                        scrubTargetFraction = initialP
                                        scrubVelocityDeg = 0f
                                        continue
                                    }
                                    val nextP = pointerToFraction(change.position)
                                    val deltaP = nextP - latestP
                                    if (abs(deltaP) > 0.0005f) {
                                        latestP = nextP
                                        scrubTargetFraction = nextP
                                        val spinDelta = deltaP * 1080f
                                        scrubSpinOffset = (scrubSpinOffset + spinDelta) % 360f
                                        scrubVelocityDeg = (scrubVelocityDeg * 0.45f + spinDelta * 18f).coerceIn(-720f, 720f)
                                        val bucket = (nextP * 20f).roundToInt()
                                        if (bucket != lastDetentBucket) {
                                            lastDetentBucket = bucket
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        currentOnScrub?.invoke(nextP)
                                    }
                                }
                                val wasCancelled = cancelled || scrubCancelling
                                scrubCancelling = false
                                isScrubbing = false
                                if (wasCancelled) {
                                    displayProgress = initialP
                                    currentOnScrubCancel?.invoke()
                                } else {
                                    currentOnScrubFinished?.invoke(latestP)
                                    currentOnVinylScrubUsed?.invoke()
                                }
                            }
                        },
                )
            }

            // Ephemeral floating Seek HUD pill (hidden at rest, visible only while scrubbing).
            if (hudVisible && durationMs > 0L) {
                val targetMs = (shownP * durationMs).toLong()
                val deltaSec = ((targetMs - scrubStartMs) / 1000L).toInt()
                val deltaText = if (deltaSec > 0) "+${deltaSec}s" else "${deltaSec}s"
                val cancelColor = if (palette.dark) Color(0xFFE88A8A) else Color(0xFFA83842)
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = (-14).dp)
                        .testTag("vinyl-seek-hud")
                        .graphicsLayer {
                            alpha = scrubAnim.coerceIn(if (hudVisible && !isScrubbing) 0.85f else 0f, 1f)
                            val sc = 0.92f + 0.08f * scrubAnim
                            scaleX = sc
                            scaleY = sc
                        }
                        .background(
                            color = if (palette.dark) Color(0xE6131614) else Color(0xEDFBFCFA),
                            shape = RoundedCornerShape(50),
                        )
                        .border(1.dp, if (scrubCancelling) cancelColor else palette.accent, RoundedCornerShape(50))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (scrubCancelling) {
                        Text(
                            "Release to cancel",
                            style = spaceStyle(11.5f, FontWeight.Bold, cancelColor),
                        )
                    } else {
                        Text(
                            deltaText,
                            style = spaceStyle(11.5f, FontWeight.Bold, palette.accent, tabular = true),
                        )
                        Box(Modifier.size(1.dp, 12.dp).background(palette.line))
                        Text(
                            "${formatDuration(targetMs)} / ${formatDuration(durationMs)}",
                            style = spaceStyle(11.5f, FontWeight.Medium, palette.ink, tabular = true),
                        )
                    }
                }
            }

            // First-time subtle hint shown until the listener completes one vinyl scrub.
            if (showVinylSeekHint && scrubEnabled && !isScrubbing && !hudVisible && holdProgress < 0.05f) {
                Text(
                    text = "Hold vinyl 1s to seek",
                    style = spaceStyle(10.5f, FontWeight.Medium, palette.muted),
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 2.dp, end = 4.dp)
                        .testTag("vinyl-seek-hint")
                        .background(palette.surface.copy(alpha = 0.90f), RoundedCornerShape(50))
                        .border(1.dp, palette.line, RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/** The 2.5D vinyl disc: soft layered shadow, radial body sheen, beveled outer rim, and pressed grooves. */
@Composable
private fun RecordDisc(s: Float, palette: NeuPalette) {
    Canvas(Modifier.fillMaxSize()) {
        val unit = size.width / RECORD_D
        val c = Offset(size.width / 2f, size.height / 2f)
        val outerR = size.width / 2f

        // Layered soft elevation shadow (renders crisply on hardware and Robolectric).
        val shadowCenter = Offset(c.x + 5.5f * unit, c.y + 8.5f * unit)
        drawCircle(
            brush = Brush.radialGradient(
                0f to palette.recordShadow.copy(alpha = if (palette.dark) 0.65f else 0.58f),
                0.78f to palette.recordShadow.copy(alpha = if (palette.dark) 0.42f else 0.32f),
                1f to Color.Transparent,
                center = shadowCenter,
                radius = outerR * 1.09f,
            ),
            radius = outerR * 1.09f,
            center = shadowCenter,
        )

        // Slightly beveled 2.5D vinyl body with radial tonal depth.
        val bodyCenter = if (palette.dark) Color(0xFF242A26) else Color(0xFF212824)
        val bodyMid = palette.record
        val bodyEdge = if (palette.dark) Color(0xFF0E110F) else Color(0xFF0B0E0C)
        drawCircle(
            brush = Brush.radialGradient(
                0f to bodyCenter,
                0.35f to bodyMid,
                0.86f to bodyMid,
                1f to bodyEdge,
                center = c,
                radius = outerR,
            ),
            radius = outerR,
            center = c,
        )

        // Pressed concentric grooves with two subtle smooth track-gap bands.
        val sw = 0.58f * unit
        for (k in 0 until 26) {
            val isGap = k == 7 || k == 16
            if (isGap) continue
            val d = (205.2f - k * 5.25f) * unit
            drawCircle(
                if (k % 2 == 0) palette.grooveOdd else palette.grooveEven,
                radius = d / 2f - sw / 2f,
                center = c,
                style = Stroke(sw),
            )
        }
        // Subtle glossy dead-wax run-out band just outside the paper label.
        drawCircle(
            color = Color.White.copy(alpha = 0.055f),
            radius = 30.5f * unit,
            center = c,
            style = Stroke(5.5f * unit),
        )
        // Beveled 2.5D outer rim catching soft studio light from top-left.
        drawCircle(
            brush = Brush.linearGradient(
                0f to Color.White.copy(alpha = if (palette.dark) 0.30f else 0.36f),
                0.45f to Color.White.copy(alpha = 0.06f),
                0.82f to Color.Black.copy(alpha = 0.25f),
                1f to Color.Black.copy(alpha = 0.45f),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
            radius = outerR - 0.85f * unit,
            center = c,
            style = Stroke(1.7f * unit),
        )
    }
}

/** Anisotropic vinyl sheen: two opposing diagonal studio light wedges across the disc. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawAnisotropicVinylSheen(strength: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val outerR = size.width / 2f - 1.5f
    drawCircle(
        brush = Brush.sweepGradient(
            0.00f to Color.Transparent,
            0.08f to Color(0xFFDCE7F2).copy(alpha = strength),
            0.16f to Color.Transparent,
            0.46f to Color.Transparent,
            0.56f to Color(0xFFE4ECF4).copy(alpha = strength * 0.9f),
            0.66f to Color.Transparent,
            1.00f to Color.Transparent,
            center = c,
        ),
        radius = outerR,
        center = c,
    )
}

/** The groove highlights: two hairline arcs (0.16–0.86 rad on 187, 4.12–4.58 rad on 177), mint at 16 %. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHighlights(s: Float) {
    val unit = size.width / RECORD_D
    val color = Color(0xFFB3D7CE).copy(alpha = 0.1647f)
    fun arc(d: Float, inner: Float, from: Float, to: Float) {
        val r = d / 2f * unit
        val w = r * (1f - inner)
        val rr = r - w / 2f
        val c = Offset(size.width / 2f, size.height / 2f)
        drawArc(
            color,
            startAngle = Math.toDegrees(from.toDouble()).toFloat(),
            sweepAngle = Math.toDegrees((to - from).toDouble()).toFloat(),
            useCenter = false,
            topLeft = Offset(c.x - rr, c.y - rr),
            size = Size(rr * 2f, rr * 2f),
            style = Stroke(w),
        )
    }
    arc(187f, 0.99465f, 0.16f, 0.86f)
    arc(177f, 0.99435f, 4.12f, 4.58f)
}

// ---------------------------------------------------------------------------
// Title, format and details
// ---------------------------------------------------------------------------

/** Title (Inter Bold 30, -3 %) over the artist (Inter 14), cross-fading from [outgoing] with [settle]. */
@Composable
internal fun NeuTitle(
    face: SongFace,
    outgoing: SongFace?,
    settle: Float,
    palette: NeuPalette,
    modifier: Modifier = Modifier,
    titleSize: Float = 30f,
    centered: Boolean = false,
) {
    @Composable
    fun Lines(f: SongFace, alpha: Float) {
        Column(
            Modifier.graphicsLayer { this.alpha = alpha },
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text(
                f.title,
                style = gotischStyle(titleSize, FontWeight.Bold, palette.ink, tracking = 0.2.sp),
                maxLines = if (centered) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            )
            Text(
                f.artist,
                style = spaceStyle(14f, FontWeight.Medium, palette.muted),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            )
        }
    }
    Box(modifier) {
        if (outgoing != null) Lines(outgoing, 1f - settle)
        Lines(face, if (outgoing != null) settle else 1f)
    }
}

/**
 * The format key ("LOSSLESS", 132 × 36 on a 48 dp touch target): quality glyph,
 * the tag in Plex Mono, a divider and a chevron that turns up while pressed.
 */
@Composable
internal fun NeuFormatPill(
    label: String,
    spoken: String,
    palette: NeuPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    pressedOverride: Float? = null,
) {
    val displayLabel = remember(label) { label.trim().replace(Regex("\\s+"), "   ") }
    val style = eduHandStyle(11.5f, palette.ink, tracking = 0.25.sp)
    val source = remember { MutableInteractionSource() }
    val p = pressedOverride ?: pressProgress(source, PressTiming.Lossless)
    Box(
        modifier
            .widthIn(min = 132.dp)
            .height(44.dp)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClickLabel = "Show audio details", onClick = onClick)
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .widthIn(min = 132.dp)
                .height(36.dp)
                .graphicsLayer {
                    translationY = 1.dp.toPx() * p
                    val s = 1f - 0.02f * p
                    scaleX = s
                    scaleY = s
                }
                .neuSculptedKey(
                    palette = palette,
                    radius = 11.dp,
                    press = p,
                    fillOverride = palette.pill,
                )
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(22.dp)
                        .background(palette.accent.copy(alpha = if (palette.dark) 0.16f else 0.11f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    NeuIcon(NeuGlyph.Lossless, palette.accent, size = 13.dp)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    displayLabel,
                    style = style,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.offset(y = (-0.5).dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(12.dp))
                Box(Modifier.size(1.dp, 16.dp).background(palette.pillLine))
                Spacer(Modifier.width(8.dp))
                NeuIcon(NeuGlyph.Chevron, palette.muted, Modifier.graphicsLayer { rotationZ = 180f * p })
            }
        }
    }
}

/** One fact on the details card. */
internal class AudioFact(val label: String, val value: String)

/** The details card's four facts: codec, sample rate, bit depth and bitrate ("—" when unknown). */
internal fun audioFields(format: String?, sampleRateHz: Int?, bitDepth: Int?, kbps: Int?): List<AudioFact> {
    val rate = sampleRateHz?.takeIf { it > 0 }
    val khz = rate?.let { if (it % 1000 == 0) "${it / 1000} kHz" else "%.1f kHz".format(Locale.ROOT, it / 1000.0) }
    return listOf(
        AudioFact("CODEC", format?.uppercase(Locale.ROOT) ?: "—"),
        AudioFact("SAMPLE RATE", khz ?: "—"),
        AudioFact("BIT DEPTH", bitDepth?.takeIf { it > 0 }?.let { "$it-bit" } ?: "—"),
        AudioFact("BITRATE", kbps?.takeIf { it > 0 }?.let { "$it kbps" } ?: "—"),
    )
}

/** Where the details card goes: over the time card, 6 dp above it, as wide. */
internal class DetailsAnchor {
    var bounds by mutableStateOf<Rect?>(null)
}

/** Records the time card's place in the window for the details card. */
internal fun Modifier.detailsAnchor(anchor: DetailsAnchor): Modifier = onGloballyPositioned {
    val p = it.positionInWindow()
    anchor.bounds = Rect(p.x, p.y, p.x + it.size.width, p.y + it.size.height)
}

/** The card's opening, as the "Animated audio details" component plays it. */
internal class DetailsPhases {
    /** Start → Expanded (205 ms ease out): the bar opens into the card. */
    val open = Animatable(0f)
    /** → Primary specs (135 ms ease in and out): the divider and codec / sample rate. */
    val primary = Animatable(0f)
    /** → All specs (130 ms ease in and out): bit depth and bitrate. */
    val rest = Animatable(0f)

    suspend fun play(still: Boolean) {
        if (still) { open.snapTo(1f); primary.snapTo(1f); rest.snapTo(1f); return }
        open.snapTo(0f); primary.snapTo(0f); rest.snapTo(0f)
        kotlinx.coroutines.delay(12)
        open.animateTo(1f, tween(205, easing = FigmaEaseOut))
        kotlinx.coroutines.delay(12)
        primary.animateTo(1f, tween(135, easing = FigmaEaseInOut))
        kotlinx.coroutines.delay(12)
        rest.animateTo(1f, tween(130, easing = FigmaEaseInOut))
    }
}

/**
 * The audio details overlay (frames 15:74 / 15:188): the page dims, and the
 * card opens over the time card in three steps. A tap outside or on ×
 * closes it. The overlay dissolves in and out over 100 ms.
 */
@Composable
internal fun NeuAudioDetails(
    shown: Boolean,
    fields: List<AudioFact>,
    palette: NeuPalette,
    anchor: DetailsAnchor,
    onDismiss: () -> Unit,
) {
    val still = com.harmony.core.ui.theme.reducedMotion
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val fade = remember { Animatable(0f) }
    val phases = remember { DetailsPhases() }
    var present by remember { mutableStateOf(false) }
    LaunchedEffect(shown) {
        if (shown) {
            present = true
            kotlinx.coroutines.coroutineScope {
                launch { fade.animateTo(1f, if (still) snap() else tween(100, easing = FigmaEaseOut)) }
                launch { phases.play(still) }
            }
        } else if (present) {
            fade.animateTo(0f, if (still) snap() else tween(100, easing = FigmaEaseOut))
            present = false
        }
    }
    if (!present) return
    val bounds = anchor.bounds ?: return
    Popup(
        popupPositionProvider = object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) = IntOffset.Zero
        },
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, clippingEnabled = false),
    ) {
        val density = LocalDensity.current
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = fade.value }
                .background(palette.scrim)
                .pointerInput(Unit) { detectTapGestures { currentOnDismiss() } },
        ) {
            with(density) {
                val winH = maxHeight.toPx()
                val cardH = 160.dp.toPx()
                val below = bounds.bottom + 8.dp.toPx()
                val topPx = if (below + cardH <= winH - 12.dp.toPx()) below else (bounds.top - cardH - 8.dp.toPx()).coerceAtLeast(12.dp.toPx())
                NeuAudioDetailsCard(
                    fields, palette, bounds.width.toDp(), phases, onDismiss,
                    Modifier.offset { IntOffset(bounds.left.toInt(), topPx.toInt()) },
                )
            }
        }
    }
}

/**
 * The card (345 × ~154): a lavender square and "AUDIO DETAILS", ×, a rule,
 * then codec and sample rate, bit depth and bitrate in two columns.
 * [phases] carries it from the 49 dp bar to the whole card.
 */
@Composable
internal fun NeuAudioDetailsCard(
    fields: List<AudioFact>,
    palette: NeuPalette,
    width: Dp,
    phases: DetailsPhases,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val open = phases.open.value
    val primary = phases.primary.value
    val rest = phases.rest.value
    Box(
        modifier
            .width(width)
            .graphicsLayer {
                translationY = 13.dp.toPx() * (1f - open)
                alpha = 0.86f + 0.14f * open
            }
            .neuSculptedKey(
                palette = palette,
                radius = 16.dp,
                fillOverride = palette.pill,
            )
            .clip(RoundedCornerShape(16.dp))
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics(mergeDescendants = true) {
                contentDescription = "Audio details: " + fields.joinToString(", ") { "${it.label.lowercase(Locale.ROOT)} ${it.value}" }
            },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height((48f + 106f * open).dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(47.dp)
                    .padding(start = 16.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).background(palette.accent, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(8.dp))
                Text(
                    "AUDIO DETAILS",
                    style = plexStyle(11f, palette.ink, tracking = 0.33.sp),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = "Close audio details" },
                    contentAlignment = Alignment.Center,
                ) { NeuIcon(NeuGlyph.Close, palette.ink) }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(1.dp)
                    .graphicsLayer { alpha = open }
                    .background(palette.pillLine),
            )
            @Composable
            fun Fact(f: AudioFact?, alpha: Float, accent: Boolean = false) {
                if (f == null) return
                Column(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            this.alpha = alpha
                            translationY = 8.dp.toPx() * (1f - alpha)
                        },
                ) {
                    Text(f.label, style = plexStyle(9f, palette.muted, tracking = 0.27.sp), maxLines = 1)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        f.value,
                        style = eduHandStyle(13f, if (accent) palette.accent else palette.ink),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp),
            ) {
                Column(
                    Modifier.weight(1f).padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    Fact(fields.getOrNull(0), primary, accent = true)
                    Fact(fields.getOrNull(2), rest)
                }
                Box(
                    Modifier
                        .fillMaxHeight()
                        .width(1.dp)
                        .graphicsLayer { alpha = primary }
                        .background(palette.pillLine),
                )
                Column(
                    Modifier.weight(1f).padding(start = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    Fact(fields.getOrNull(1), primary)
                    Fact(fields.getOrNull(3), rest)
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// The time card
// ---------------------------------------------------------------------------

/**
 * The time card (345 × 138, radius 12): "ELAPSED" over the time in a
 * dot-matrix face, the waveform standing on a hairline (bars 2.15 wide
 * every 4.7, played in the accent), and the start and the length under
 * it. Tap or drag the waveform to seek; a screen reader sets the position.
 */
@Composable
internal fun NeuTimeCard(
    elapsed: String,
    elapsedAlpha: Float,
    /** How long a digit takes to roll; 0 snaps (dragging, reduced motion). */
    elapsedMs: Int,
    /** The time went forward: digits roll up; back (a restart, a seek back): down. */
    forward: Boolean,
    duration: String,
    outgoingDuration: String?,
    settle: Float,
    progress: Float,
    waveform: FloatArray,
    palette: NeuPalette,
    onScrub: (Float) -> Unit,
    onScrubFinished: (Float) -> Unit,
    onScrubCancel: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    level: Float = 0f,
    playing: Boolean = false,
    progressProvider: (() -> Float)? = null,
    levelProvider: (() -> Float)? = null,
) {
    val currentOnScrub by rememberUpdatedState(onScrub)
    val currentOnScrubFinished by rememberUpdatedState(onScrubFinished)
    val currentOnScrubCancel by rememberUpdatedState(onScrubCancel)
    val fraction = progress.coerceIn(0f, 1f)
    val timeSize = if (compact) 30f else 40f
    val drop = if (compact) 20f else 0f
    val height = (138f - drop).dp
    // The card is laid out to the dp; its small labels grow with the system font only so far.
    val fontScale = LocalDensity.current.fontScale
    val labelSp = (10f * min(fontScale, 1.3f) / fontScale).sp
    val small = plexStyle(10f, palette.muted).copy(fontSize = labelSp, lineHeight = (13f / fontScale).sp)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .neuSculptedKey(
                palette = palette,
                radius = 16.dp,
                recessed = true,
            ),
    ) {
        // Subtle recessed inner top lip shadow for 2.5D hardware display bay depth.
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = if (palette.dark) 0.22f else 0.06f),
                        1f to Color.Transparent,
                    ),
                ),
        )
        // Live status dot + "ELAPSED" label with clean spacing above the rolling digits.
        Row(
            Modifier.offset(14.dp, 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (playing) {
                    Box(
                        Modifier
                            .size(9.dp)
                            .background(palette.accent.copy(alpha = 0.26f), CircleShape),
                    )
                }
                Box(
                    Modifier
                        .size(5.dp)
                        .background(
                            if (playing) palette.accent else palette.muted.copy(alpha = 0.45f),
                            CircleShape,
                        ),
                )
            }
            Spacer(Modifier.width(6.dp))
            Text("ELAPSED", style = small.copy(letterSpacing = 0.65.sp), maxLines = 1)
        }
        // Proportional, unclipped rolling elapsed time with clear breathing room below "ELAPSED".
        val px = with(LocalDensity.current) { timeSize.dp.toSp() }
        val line = with(LocalDensity.current) { (timeSize * 1.18f).dp.toSp() }
        val style = TextStyle(fontFamily = Bitcount, fontWeight = FontWeight.SemiBold, fontSize = px, lineHeight = line, color = palette.ink)
        RollingText(
            text = elapsed,
            style = style,
            cell = (timeSize * 0.66f).dp,
            colonCell = (timeSize * 0.40f).dp,
            cellHeight = (timeSize * 1.24f).dp,
            forward = forward,
            durationMs = elapsedMs,
            modifier = Modifier
                .offset(14.dp, if (compact) 23.dp else 26.dp)
                .graphicsLayer { alpha = elapsedAlpha }
                .clearAndSetSemantics { contentDescription = "Elapsed $elapsed" },
        )
        Box(
            Modifier
                .offset(y = (78f - drop).dp)
                .fillMaxWidth()
                .height(40.dp)
                .semantics {
                    contentDescription = "Playback position"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    setProgress { target -> currentOnScrubFinished(target.coerceIn(0f, 1f)); true }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val trackWidth = size.width - 28.dp.toPx()
                        if (trackWidth > 0f) {
                            currentOnScrubFinished(((offset.x - 14.dp.toPx()) / trackWidth).coerceIn(0f, 1f))
                        }
                    }
                }
                .pointerInput(Unit) {
                    var x = 0f
                    fun at(v: Float): Float? {
                        val trackWidth = size.width - 28.dp.toPx()
                        return if (trackWidth > 0f) ((v - 14.dp.toPx()) / trackWidth).coerceIn(0f, 1f) else null
                    }
                    detectHorizontalDragGestures(
                        onDragStart = { start ->
                            x = start.x
                            at(x)?.let { currentOnScrub(it) }
                        },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            x += amount
                            at(x)?.let { currentOnScrub(it) }
                        },
                        onDragEnd = { at(x)?.let { currentOnScrubFinished(it) } },
                        onDragCancel = { currentOnScrubCancel() },
                    )
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val u = density
                // The baseline, 1 dp, under the bars' feet.
                drawRect(palette.line, topLeft = Offset(14f * u, 36f * u), size = Size(size.width - 28f * u, 1f * u))
                if (waveform.isEmpty()) return@Canvas
                val drawFraction = (progressProvider?.invoke() ?: progress).coerceIn(0f, 1f)
                val drawLevel = levelProvider?.invoke() ?: level
                val barW = 2.3f * u
                val step = 4.7f * u
                val inset = 14f * u
                val count = ((size.width - 2 * inset - barW) / step).toInt().coerceAtLeast(0) + 1
                val base = 37f * u
                val playhead = drawFraction * (count - 1)
                for (i in 0 until count) {
                    val src = waveform[(i.toFloat() / count * waveform.size).toInt().coerceIn(0, waveform.lastIndex)]
                    val near = (1f - kotlin.math.abs(i - playhead) / 4f).coerceIn(0f, 1f)
                    val v = (src * (1f + 0.35f * drawLevel * near * near)).coerceIn(0f, 1f)
                    val h = max(7f * u, v * 34.3f * u)
                    val played = (i + 0.5f) / count <= drawFraction
                    val barX = inset + i * step
                    val isPlayhead = kotlin.math.abs(i - playhead) < 1.1f
                    if (playing && isPlayhead) {
                        drawRoundRect(
                            palette.accent.copy(alpha = 0.28f),
                            topLeft = Offset(barX - 1.4f * u, base - h - 1f * u),
                            size = Size(barW + 2.8f * u, h + 2f * u),
                            cornerRadius = CornerRadius(barW),
                        )
                    }
                    drawRoundRect(
                        if (played) palette.accent else palette.waveRest,
                        topLeft = Offset(barX, base - h),
                        size = Size(barW, h),
                        cornerRadius = CornerRadius(barW / 2f),
                    )
                }
            }
        }
        Text("0:00", style = small.copy(letterSpacing = 0.6.sp), modifier = Modifier.offset(14.dp, (121f - drop).dp))
        Box(Modifier.align(Alignment.TopEnd).offset(x = (-14).dp, y = (121f - drop).dp)) {
            if (outgoingDuration != null) Text(outgoingDuration, style = small, modifier = Modifier.graphicsLayer { alpha = 1f - settle })
            Text(duration, style = small, modifier = Modifier.graphicsLayer { alpha = if (outgoingDuration != null) settle else 1f })
        }
    }
}

// ---------------------------------------------------------------------------
// The mix and the listening tools
// ---------------------------------------------------------------------------

/** "Start a mix from this song": aurora-rimmed sculpted bar with luminous spark well, optional trailing label, and chevron. */
@Composable
internal fun NeuMixButton(
    text: String,
    palette: NeuPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingLabel: String? = null,
) {
    val source = remember { MutableInteractionSource() }
    val p = pressProgress(source, PressTiming.Standard)
    val shape = RoundedCornerShape(16.dp)
    val auroraBorder = Brush.horizontalGradient(
        0f to palette.accent.copy(alpha = if (palette.dark) 0.58f else 0.45f),
        0.52f to palette.line,
        1f to palette.rimShadow.copy(alpha = if (palette.dark) 0.6f else 0.55f),
    )
    Box(
        modifier
            .widthIn(max = 328.dp)
            .fillMaxWidth()
            .height(50.dp)
            .graphicsLayer {
                translationY = 1.dp.toPx() * p
                val s = 1f - 0.02f * p
                scaleX = s
                scaleY = s
            }
            .neuSculptedKey(
                palette = palette,
                radius = 16.dp,
                press = p,
                active = 0.25f * (1f - p * 0.4f),
                borderBrushOverride = auroraBorder,
            )
            .clip(shape)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = text }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(30.dp)
                    .background(palette.accent.copy(alpha = if (palette.dark) 0.18f else 0.12f), CircleShape)
                    .border(0.8.dp, palette.accent.copy(alpha = 0.28f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                NeuIcon(NeuGlyph.Spark, palette.accent, size = 16.dp)
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text,
                style = interStyle(13f, FontWeight.SemiBold, palette.ink),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (trailingLabel != null) {
                Text(
                    trailingLabel,
                    style = interStyle(11.5f, FontWeight.SemiBold, palette.accent),
                    maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp, end = 6.dp),
                )
            }
            NeuIcon(
                NeuGlyph.Chevron,
                palette.muted,
                Modifier.padding(end = 4.dp).graphicsLayer { rotationZ = -90f },
                size = 11.dp,
            )
        }
    }
}

/** One listening tool inside the floating sculpted dock tray. */
internal class NeuTool(
    val label: String,
    val glyph: NeuGlyph?,
    val vector: ImageVector?,
    val active: Boolean,
    val onClick: () -> Unit,
    val clickLabel: String? = null,
)

/** The listening tools housed in one cohesive floating 2.5D dock tray. */
@Composable
internal fun NeuTools(
    tools: List<NeuTool>,
    palette: NeuPalette,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val large = LocalDensity.current.fontScale > 1.3f
    val dockShape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .fillMaxWidth()
            .neuSculptedKey(
                palette = palette,
                radius = 18.dp,
                recessed = true,
                fillOverride = palette.dockFill,
            )
            .clip(dockShape)
            .padding(horizontal = if (compact) 5.dp else 6.dp, vertical = if (compact) 4.dp else 5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tools.forEach { tool ->
            val source = remember { MutableInteractionSource() }
            val p = pressProgress(source, PressTiming.Standard)
            val activeLevel = if (tool.active) 1f else 0f
            val highlight = max(activeLevel, p)
            val tint = if (tool.active) palette.accent else lerp(palette.ink, palette.accent, p * 0.5f)
            Column(
                Modifier
                    .weight(1f)
                    .heightIn(min = if (compact) 42.dp else 48.dp)
                    .graphicsLayer {
                        translationY = 1.dp.toPx() * p
                        val s = 1f - 0.03f * p
                        scaleX = s
                        scaleY = s
                    }
                    .then(
                        if (highlight > 0.02f) {
                            Modifier.neuSculptedKey(
                                palette = palette,
                                radius = 13.dp,
                                press = p * 0.5f,
                                active = activeLevel * 0.55f,
                                fillOverride = if (tool.active) palette.pressed else palette.surfaceTop,
                            )
                        } else Modifier,
                    )
                    .clip(RoundedCornerShape(13.dp))
                    .clickable(
                        interactionSource = source,
                        indication = null,
                        role = Role.Button,
                        onClickLabel = tool.clickLabel,
                        onClick = tool.onClick,
                    )
                    .semantics(mergeDescendants = true) {}
                    .padding(vertical = if (compact) 4.dp else 6.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.size(if (compact) 19.dp else 22.dp), contentAlignment = Alignment.Center) {
                    when {
                        tool.glyph != null -> NeuIcon(tool.glyph, tint, size = if (compact) 16.dp else 18.dp)
                        tool.vector != null -> Icon(tool.vector, contentDescription = null, tint = tint, modifier = Modifier.size(if (compact) 16.dp else 19.dp))
                    }
                }
                Spacer(Modifier.height(if (compact) 2.dp else 4.dp))
                Text(
                    tool.label,
                    style = interStyle(if (compact) 10f else 10.5f, FontWeight.Medium, if (tool.active) palette.accent else palette.muted),
                    maxLines = if (large) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                )
            }
        }
    }
}
