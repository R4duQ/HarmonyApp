package com.harmony.feature.player.neu

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Inter at [size] with Figma's 130 % line height. */
internal fun interStyle(size: Float, weight: FontWeight, color: Color, tracking: TextUnit = TextUnit.Unspecified) = TextStyle(
    fontFamily = Inter,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = (size * 1.3f).sp,
    letterSpacing = tracking,
    color = color,
)

/** IBM Plex Mono Medium at [size], 130 % line height. */
internal fun plexStyle(size: Float, color: Color, tracking: TextUnit = TextUnit.Unspecified) = TextStyle(
    fontFamily = PlexMono,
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
) {
    val p = stateProgress(on, "toggle-$glyph")
    Box(
        modifier
            .size(44.dp, 42.dp)
            .graphicsLayer {
                translationY = 1.dp.toPx() * p
                val s = 1f - 0.02f * p
                scaleX = s
                scaleY = s
            }
            .neuSculptedKey(
                palette = palette,
                radius = 15.dp,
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
        }
    }
}

/**
 * Play / pause kinetic machined dial (72 dp dome inside an 88 dp recessed
 * metallic ring): ambient accent glow halo and a rotating sweeping accent arc
 * while playing; smooth scale-rotate morph between Play and Pause.
 */
@Composable
internal fun NeuPlayButton(
    look: Float,
    onClick: () -> Unit,
    contentDescription: String,
    palette: NeuPalette,
    modifier: Modifier = Modifier,
) {
    val still = com.harmony.core.ui.theme.reducedMotion
    val orbitAngle = if (!still && look > 0.05f) {
        val transition = rememberInfiniteTransition(label = "play-dial-orbit")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 6_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbit-angle",
        )
        angle
    } else 0f

    val domeTop = if (palette.dark) {
        lerp(Color(0xFFB7B3FF), Color(0xFFC8C4FF), look)
    } else {
        lerp(Color(0xFF2D2E35), Color(0xFF534FA0), look)
    }
    val domeBottom = if (palette.dark) {
        lerp(Color(0xFF7D78D1), Color(0xFF8C87E6), look)
    } else {
        lerp(Color(0xFF131418), Color(0xFF2C2955), look)
    }
    val bezelBorder = Brush.verticalGradient(
        listOf(
            palette.rimShadow,
            palette.line,
            palette.rimHighlight.copy(alpha = if (palette.dark) 0.16f else 0.9f),
        ),
    )

    Box(
        modifier
            .size(88.dp)
            .drawBehind {
                if (look > 0.01f) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to palette.accentGlow.copy(alpha = palette.accentGlow.alpha * 1.15f * look),
                            0.65f to palette.accentGlow.copy(alpha = palette.accentGlow.alpha * 0.45f * look),
                            1f to Color.Transparent,
                            center = c,
                            radius = size.width * 0.64f,
                        ),
                        radius = size.width * 0.64f,
                        center = c,
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Outer recessed bezel housing.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(listOf(palette.wellFill, palette.surfaceBottom)),
                    CircleShape,
                )
                .border(1.dp, bezelBorder, CircleShape),
        )
        // Kinetic sweeping accent ring around perimeter while playing.
        if (look > 0.01f) {
            Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = look; rotationZ = orbitAngle }) {
                val strokeW = 2.4.dp.toPx()
                val inset = strokeW / 2f + 1.dp.toPx()
                val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
                drawArc(
                    brush = Brush.sweepGradient(
                        0f to Color.Transparent,
                        0.28f to palette.accent.copy(alpha = 0.2f),
                        0.6f to palette.accent,
                        0.72f to palette.repeatDot,
                        0.85f to palette.accent.copy(alpha = 0.35f),
                        1f to Color.Transparent,
                    ),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(strokeW),
                )
            }
        }
        // Inner tactile dome actuator.
        Box(
            Modifier
                .size(72.dp)
                .drawBehind {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val lift = 1f - look * 0.45f
                    drawCircle(
                        color = palette.keyShadow.copy(alpha = palette.keyShadow.alpha * 1.45f * lift),
                        radius = size.width / 2f + 1.5.dp.toPx(),
                        center = Offset(c.x, c.y + (3.5f * lift).dp.toPx()),
                    )
                }
                .graphicsLayer {
                    translationY = 1.5.dp.toPx() * look
                    val s = 1f - 0.025f * look
                    scaleX = s
                    scaleY = s
                }
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(domeTop, domeBottom)), CircleShape)
                .border(
                    1.dp,
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = if (palette.dark) 0.42f else 0.24f),
                            Color.White.copy(alpha = 0.04f),
                            Color.Black.copy(alpha = 0.28f),
                        ),
                    ),
                    CircleShape,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            // Subtle top specular dome highlight.
            Canvas(Modifier.fillMaxSize()) {
                val inset = 5.dp.toPx()
                drawArc(
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (palette.dark) 0.26f else 0.18f),
                        0.5f to Color.Transparent,
                    ),
                    startAngle = 205f,
                    sweepAngle = 130f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    style = Stroke(1.4.dp.toPx()),
                )
            }
            NeuIcon(
                NeuGlyph.Play,
                palette.playIcon,
                Modifier.graphicsLayer {
                    alpha = 1f - look
                    val s = 0.84f + 0.16f * (1f - look)
                    scaleX = s
                    scaleY = s
                    rotationZ = -18f * look
                },
            )
            NeuIcon(
                NeuGlyph.Pause,
                palette.playIcon,
                Modifier.graphicsLayer {
                    alpha = look
                    val s = 0.84f + 0.16f * look
                    scaleX = s
                    scaleY = s
                    rotationZ = 18f * (1f - look)
                },
            )
        }
    }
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
) {
    NeuPressButton(
        onClick = onClick, contentDescription = contentDescription,
        width = 56.dp, height = 52.dp, radius = 19.dp, palette = palette,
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
    trailing: @Composable () -> Unit = {},
    menu: @Composable () -> Unit = {},
) {
    Column(modifier.fillMaxWidth().height(76.dp)) {
        Row(
            Modifier.fillMaxWidth().height(64.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NeuPressButton(
                onClick = onBack, contentDescription = "Back — collapse player",
                width = 42.dp, height = 42.dp, radius = 14.dp, palette = palette,
                pressedShiftX = (-2.5).dp,
            ) { NeuIcon(NeuGlyph.Back, palette.ink) }
            Column(
                Modifier.weight(1f).padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "NOW PLAYING FROM",
                    style = plexStyle(9f, palette.muted, tracking = 0.63.sp),
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.3.dp))
                Box(contentAlignment = Alignment.Center) {
                    val style = interStyle(12f, FontWeight.Medium, palette.ink)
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
                        width = 42.dp, height = 42.dp, radius = 14.dp, palette = palette,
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
        Spacer(Modifier.height(11.dp))
    }
}

/** Favourite: a 42 dp sculpted squircle key; fills with the accent and soft glow when favourited. */
@Composable
internal fun NeuFavoriteButton(isFavorite: Boolean, onToggle: () -> Unit, palette: NeuPalette, modifier: Modifier = Modifier) {
    val p = stateProgress(isFavorite, "favorite")
    NeuPressButton(
        onClick = onToggle,
        contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites",
        width = 42.dp, height = 42.dp, radius = 14.dp, palette = palette,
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

/** The assembly in the frame: the 229 dp cover and the 214 dp record beside it, 336 across. */
internal const val ASSEMBLY_W = 336f
internal const val ASSEMBLY_H = 229f

/** The album section's own height in the frame; the assembly sits 28.6 dp down it. */
internal const val ALBUM_SECTION_H = 288f
private const val ALBUM_TOP = 28.6f

/** The record, relative to the cover. */
private const val RECORD_X = 122f
private const val RECORD_Y = 7.5f
private const val RECORD_D = 214f

/**
 * The cover with the record behind it (Figma's "Album and record
 * assembly"): the record's 24 grooves, its two highlights and its label
 * turn with [spin] and show with [gloss]; [tuck] slides it under the cover.
 * The cover cross-fades from [outgoingArt] to [artworkUri] with [settle].
 * Scales down to fit, never up.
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
) {
    val bias = ALBUM_TOP / (ALBUM_SECTION_H - ASSEMBLY_H) * 2f - 1f
    BoxWithConstraints(modifier, contentAlignment = androidx.compose.ui.BiasAlignment(0f, bias)) {
        val s = min(min(maxWidth.value / ASSEMBLY_W, maxHeight.value / ASSEMBLY_H), 1f).coerceAtLeast(0.1f)
        val sleeveCorner = (14f * s).dp
        val sleeveShape = RoundedCornerShape(sleeveCorner)
        Box(Modifier.size((ASSEMBLY_W * s).dp, (ASSEMBLY_H * s).dp)) {
            // 2.5D vinyl disc emerging from the sleeve pocket.
            Box(
                Modifier
                    .offset((RECORD_X * s).dp, (RECORD_Y * s).dp)
                    .graphicsLayer { translationX = -TUCK_DP * s * density * (tuckProvider?.invoke() ?: tuck) }
                    .size((RECORD_D * s).dp)
                    .clearAndSetSemantics {},
            ) {
                RecordDisc(s, palette)
                // The rotating face: anisotropic vinyl sheen, subtle highlights and center label.
                Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = spinProvider?.invoke() ?: spin }) {
                    Canvas(Modifier.fillMaxSize()) {
                        val sheen = 0.14f + 0.10f * (glossProvider?.invoke() ?: gloss)
                        drawAnisotropicVinylSheen(sheen)
                    }
                    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = glossProvider?.invoke() ?: gloss }) {
                        drawHighlights(s)
                    }
                    // Recessed contact shadow ring around the paper label.
                    Box(
                        Modifier
                            .offset((82.5f * s).dp, (82.5f * s).dp)
                            .size((49f * s).dp)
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
                        cornerRadius = (22f * s).dp,
                        modifier = Modifier
                            .offset((85f * s).dp, (85f * s).dp)
                            .size((44f * s).dp)
                            .clip(CircleShape),
                    )
                    // Subtle glossy sheen over the printed center label.
                    Box(
                        Modifier
                            .offset((85f * s).dp, (85f * s).dp)
                            .size((44f * s).dp)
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
                // Pocket cast shadow thrown by the sleeve's right edge onto the vinyl disc,
                // strictly clipped to the disc circle so nothing bleeds into the background.
                Canvas(Modifier.fillMaxSize().clip(CircleShape)) {
                    val currentTuck = tuckProvider?.invoke() ?: tuck
                    val edgeX = ((ASSEMBLY_H - RECORD_X + TUCK_DP * currentTuck) * s).dp.toPx()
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
            // 2.5D rounded album sleeve with soft elevation shadow, spine crease, and beveled rim.
            Box(
                Modifier
                    .size((ASSEMBLY_H * s).dp)
                    .drawBehind {
                        val rPx = sleeveCorner.toPx()
                        // Ambient elevation shadow.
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
                        // Tight contact shadow directly beneath the jacket.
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
                // 3D studio lighting wash, spine crease, and soft edge vignette.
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
                    // Subtle vertical spine crease along the left side of the cardboard sleeve.
                    val spineX = (11f * s).dp.toPx()
                    val creaseW = (1.1f * s).dp.toPx()
                    drawRect(
                        color = Color.Black.copy(alpha = 0.16f),
                        topLeft = Offset(spineX, 0f),
                        size = Size(creaseW, size.height),
                    )
                    drawRect(
                        color = Color.White.copy(alpha = 0.18f),
                        topLeft = Offset(spineX + creaseW, 0f),
                        size = Size(creaseW, size.height),
                    )
                }
                // Soft beveled 2.5D edge rim so the rounded sleeve corners catch light.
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
        val bodyCenter = if (palette.dark) Color(0xFF2B2B33) else Color(0xFF24292D)
        val bodyMid = palette.record
        val bodyEdge = if (palette.dark) Color(0xFF15151A) else Color(0xFF0C0E10)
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
                style = interStyle(titleSize, FontWeight.Bold, palette.ink, tracking = (-0.03f * titleSize).sp),
                maxLines = if (centered) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            )
            Text(
                f.artist,
                style = interStyle(14f, FontWeight.Normal, palette.muted),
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
    val upper = label.uppercase(Locale.ROOT)
    val style = plexStyle(10f, palette.ink, tracking = 0.7.sp)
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
                    upper,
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
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = fade.value }
                .background(palette.scrim)
                .pointerInput(Unit) { detectTapGestures { currentOnDismiss() } },
        ) {
            with(density) {
                NeuAudioDetailsCard(
                    fields, palette, bounds.width.toDp(), phases, onDismiss,
                    Modifier.offset { IntOffset(bounds.left.toInt(), (bounds.top - 6.dp.toPx()).toInt()) },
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
                        style = plexStyle(15f, if (accent) palette.accent else palette.ink),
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

/** "Start a mix from this song": aurora-rimmed sculpted bar with luminous spark well and chevron. */
@Composable
internal fun NeuMixButton(text: String, palette: NeuPalette, onClick: () -> Unit, modifier: Modifier = Modifier) {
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
internal fun NeuTools(tools: List<NeuTool>, palette: NeuPalette, modifier: Modifier = Modifier) {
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
            .padding(horizontal = 6.dp, vertical = 5.dp),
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
                    .heightIn(min = 48.dp)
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
                    .padding(vertical = 6.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                    when {
                        tool.glyph != null -> NeuIcon(tool.glyph, tint, size = 18.dp)
                        tool.vector != null -> Icon(tool.vector, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    tool.label,
                    style = interStyle(10.5f, FontWeight.Medium, if (tool.active) palette.accent else palette.muted),
                    maxLines = if (large) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                )
            }
        }
    }
}
