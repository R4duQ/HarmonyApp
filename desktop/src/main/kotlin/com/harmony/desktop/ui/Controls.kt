package com.harmony.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.player.Art
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/* The controls the pages share: the position clock, the slider and the switch. */

/**
 * The song's position, read on the frame clock: about 30 times a second while
 * it plays, four times a second while paused (to catch seeks). Read it where
 * it's drawn ([PositionText], [WaveProgress]) so only those redraw.
 */
@Composable
fun rememberPosition(playing: Boolean, read: () -> Long): State<Long> {
    val position = remember { mutableLongStateOf(read()) }
    val reader by rememberUpdatedState(read)
    LaunchedEffect(playing) {
        position.longValue = reader()
        if (playing) {
            var last = 0L
            while (true) {
                withFrameMillis { now ->
                    if (now - last >= 33L) {
                        last = now
                        position.longValue = reader()
                    }
                }
            }
        } else {
            while (true) {
                kotlinx.coroutines.delay(250L)
                val next = reader()
                if (position.longValue != next) position.longValue = next
            }
        }
    }
    return position
}

/** A horizontal slider in Harmony's colours: [value] in [range]. */
@Composable
fun HSlider(
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    colors: List<Color> = listOf(Accent.Purple, Accent.PurpleLight),
    bipolar: Boolean = false,
) {
    val c = LocalHarmonyColors.current
    val change by rememberUpdatedState(onChange)
    val rangeSpan = range.endInclusive - range.start
    fun valueAt(x: Float, widthPx: Float, padPx: Float): Float? {
        val span = widthPx - 2f * padPx
        if (span <= 0f || !x.isFinite()) return null
        val t = ((x - padPx) / span).coerceIn(0f, 1f)
        if (!t.isFinite()) return null
        return range.start + t * rangeSpan
    }
    Canvas(
        modifier
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(range) {
                detectTapGestures { o ->
                    val pad = 8.dp.toPx()
                    valueAt(o.x, size.width.toFloat(), pad)?.let(change)
                }
            }
            .pointerInput(range) {
                detectHorizontalDragGestures { ch, _ ->
                    ch.consume()
                    val pad = 8.dp.toPx()
                    valueAt(ch.position.x, size.width.toFloat(), pad)?.let(change)
                }
            },
    ) {
        val pad = 8.dp.toPx()
        val span = (size.width - 2f * pad).coerceAtLeast(0f)
        val mid = size.height / 2f
        val safeValue = if (value.isFinite()) value else range.start
        val t = if (rangeSpan == 0f) 0f else ((safeValue - range.start) / rangeSpan).coerceIn(0f, 1f)
        val x = pad + span * t
        val origin = if (bipolar) pad + span / 2f else pad
        val thick = 4.dp.toPx()
        drawLine(c.ink.copy(alpha = if (c.dark) 0.12f else 0.1f), Offset(pad, mid), Offset(pad + span, mid), strokeWidth = thick, cap = StrokeCap.Round)
        // The middle, for controls that go both ways.
        if (bipolar) drawLine(c.ink.copy(alpha = 0.3f), Offset(origin, mid - 6.dp.toPx()), Offset(origin, mid + 6.dp.toPx()), strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)
        if (kotlin.math.abs(x - origin) > 0.5f) {
            drawLine(Brush.horizontalGradient(colors, startX = minOf(x, origin), endX = maxOf(x, origin)), Offset(origin, mid), Offset(x, mid), strokeWidth = thick, cap = StrokeCap.Round)
        }
        val r = 8.dp.toPx()
        drawCircle(Color.Black.copy(alpha = 0.22f), radius = r + 1.dp.toPx(), center = Offset(x, mid + 1.5.dp.toPx()))
        drawCircle(Color.White, radius = r, center = Offset(x, mid))
        drawCircle(colors.last(), radius = r - 1.dp.toPx(), center = Offset(x, mid), style = Stroke(2.dp.toPx()))
    }
}

/** Harmony's on/off switch: an accent track when on, a quiet one when off, the knob sliding across. */
@Composable
fun HarmonySwitch(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = LocalHarmonyColors.current
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val track by animateColorAsState(
        when {
            checked -> Accent.Purple
            hovered -> c.ink.copy(alpha = 0.22f)
            else -> c.ink.copy(alpha = 0.16f)
        },
        tween(160),
    )
    val x by animateDpAsState(if (checked) 20.dp else 0.dp, tween(160))
    Box(
        modifier
            .size(width = 44.dp, height = 24.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(track)
            .hoverable(hover, enabled)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .clickable(hover, indication = null, enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .semantics { stateDescription = if (checked) "On" else "Off" }
            .padding(3.dp),
    ) {
        Box(
            Modifier
                .offset(x = x)
                .size(18.dp)
                .shadow(2.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}
