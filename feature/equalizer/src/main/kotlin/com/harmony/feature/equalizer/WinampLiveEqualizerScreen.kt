package com.harmony.feature.equalizer

import android.view.Choreographer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.harmony.core.model.EqSettings
import com.harmony.core.ui.theme.Figtree
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomColors
import com.harmony.core.ui.theme.RoomType
import com.harmony.domain.playback.AudioLevels
import com.harmony.domain.playback.EqOutput
import com.harmony.domain.playback.EqStatus
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The live 10-band equalizer, styled for Harmony's Listening Room.
 *
 * Each display frame (Choreographer.FrameCallback) polls the engine once
 * (AudioLevels.pollTelemetry: the effective band gains, the 32-bar FFT and
 * the live preamp) into arrays allocated once, then bumps [LiveDspTelemetry.frameTick].
 * Only DrawScope reads that tick, so the 60 fps loop redraws without ever
 * recomposing.
 */
@Composable
fun WinampLiveEqualizerScreen(
    eq: EqSettings,
    status: EqStatus,
    onToggleEq: () -> Unit,
    onToggleAuto: () -> Unit,
    onBand: (index: Int, gainDb: Float) -> Unit,
    onFlat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val telemetry = rememberLiveDspTelemetry()
    LiveEqualizerPanel(
        eq = eq,
        status = status,
        telemetry = telemetry,
        onToggleEq = onToggleEq,
        onToggleAuto = onToggleAuto,
        onBand = onBand,
        onFlat = onFlat,
        showEqToggle = true,
        modifier = modifier,
    )
}

@Composable
internal fun LiveEqualizerPanel(
    eq: EqSettings,
    status: EqStatus,
    telemetry: LiveDspTelemetry,
    onToggleEq: () -> Unit,
    onToggleAuto: () -> Unit,
    onBand: (index: Int, gainDb: Float) -> Unit,
    onFlat: () -> Unit,
    showEqToggle: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val room = Room
    val on = eq.enabled && !status.bitPerfect
    val auto = on && eq.auto && !eq.clarity
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Console utility bar: optional EQ toggle, AUTO pill, live preamp readout, FLAT action.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (showEqToggle) {
                ConsoleChip(
                    label = "EQ",
                    active = on,
                    dotColor = if (on) room.amber else room.faint,
                    onClick = onToggleEq,
                    description = if (on) "Equalizer on" else "Equalizer off",
                    modifier = Modifier.testTag("eq_console_toggle"),
                )
            }
            ConsoleChip(
                label = if (auto) "Auto on" else "Auto",
                active = auto,
                dotColor = if (auto) room.slate else room.faint,
                onClick = onToggleAuto,
                description = if (auto) "Auto live on" else "Auto live off",
                modifier = Modifier.testTag("eq_console_auto"),
            )
            PreampReadout(
                telemetry = telemetry,
                room = room,
                modifier = Modifier.weight(1f).height(34.dp),
            )
            ConsoleChip(
                label = "Flat",
                active = false,
                dotColor = null,
                onClick = onFlat,
                description = "Reset all bands to zero",
                modifier = Modifier.testTag("eq_flat_btn"),
            )
        }

        // Hardware path readout pill inside the console when shown standalone.
        if (showEqToggle) {
            Text(
                text = hardwareBadge(status),
                style = RoomType.micro.copy(letterSpacing = 0.4.sp, fontFeatureSettings = "tnum"),
                color = room.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(room.raised)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        LiveCanvas(
            userGains = eq.bandGainsDb,
            on = on,
            auto = auto,
            telemetry = telemetry,
            room = room,
            onBand = onBand,
            modifier = Modifier.fillMaxWidth().height(268.dp),
        )
    }
}

/** "USB DAC • 96kHz / 32-bit Float". */
internal fun hardwareBadge(status: EqStatus): String {
    val device = when (status.output) {
        EqOutput.PHONE_SPEAKER -> "SPEAKER"
        EqOutput.WIRED_HEADPHONES -> "WIRED"
        EqOutput.BLUETOOTH -> "BLUETOOTH"
        EqOutput.USB_DAC -> "USB DAC"
    }
    val rate = status.sampleRate
    val khz = when {
        rate <= 0 -> "--"
        rate % 1000 == 0 -> "${rate / 1000}kHz"
        else -> "${(rate / 100) / 10f}kHz"
    }
    val path = if (status.bitPerfect) "Bit-perfect" else "32-bit Float"
    return "$device • $khz / $path"
}

/** What the engine reported this frame; written by the frame callback, read by DrawScope. */
@Stable
class LiveDspTelemetry {
    val effectiveGains = FloatArray(EqSettings.BAND_COUNT)
    val bars = FloatArray(AudioLevels.SPECTRUM_BARS)
    val peaks = FloatArray(AudioLevels.SPECTRUM_BARS)
    var preampDb = 0f
        internal set

    /** Whether an engine answered this frame. */
    var live = false
        internal set

    /** Bumped every frame. Read it only inside DrawScope: the frame then redraws without recomposing. */
    val frameTick: MutableLongState = mutableLongStateOf(0L)

    internal fun poll(frameNanos: Long) {
        val preamp = AudioLevels.pollTelemetry(effectiveGains, bars, peaks)
        live = !preamp.isNaN()
        if (live) {
            preampDb = preamp
        } else {
            bars.fill(0f)
            peaks.fill(0f)
        }
        frameTick.longValue = frameNanos
    }
}

/**
 * Polls the engine once per display frame while the screen is started:
 * a Choreographer.FrameCallback that re-posts itself, stopped on ON_STOP.
 */
@Composable
fun rememberLiveDspTelemetry(): LiveDspTelemetry {
    val telemetry = remember { LiveDspTelemetry() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, telemetry) {
        val choreographer = Choreographer.getInstance()
        var running = false
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running) return
                telemetry.poll(frameTimeNanos)
                choreographer.postFrameCallback(this)
            }
        }
        fun start() {
            if (running) return
            running = true
            AudioLevels.startWatching()
            choreographer.postFrameCallback(callback)
        }
        fun stop() {
            if (!running) return
            running = false
            choreographer.removeFrameCallback(callback)
            AudioLevels.stopWatching()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> start()
                Lifecycle.Event.ON_STOP -> stop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) start()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            stop()
        }
    }
    return telemetry
}

private class PreampTextCache {
    var lastLive: Boolean = false
    var lastTenths: Int = Int.MIN_VALUE
    var layout: TextLayoutResult? = null
}

/** The live preamp readout pill, drawn (not composed) so it updates smoothly at 60 fps. */
@Composable
private fun PreampReadout(telemetry: LiveDspTelemetry, room: RoomColors, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = remember(room.ink, room.muted) {
        TextStyle(
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum",
            color = room.ink,
        )
    }
    val cache = remember(measurer, style) { PreampTextCache() }
    val shape = remember { RoundedCornerShape(10.dp) }
    Canvas(
        modifier
            .clip(shape)
            .background(room.raised)
            .border(1.dp, room.line, shape)
            .semantics { contentDescription = "Live preamp" },
    ) {
        telemetry.frameTick.longValue
        val live = telemetry.live
        val tenths = if (live && telemetry.preampDb.isFinite()) (telemetry.preampDb * 10f).roundToInt() else Int.MIN_VALUE
        val layout = if (cache.layout == null || cache.lastLive != live || (live && cache.lastTenths != tenths)) {
            val text = if (live) "PREAMP ${fmtDb(telemetry.preampDb)}" else "PREAMP --"
            cache.lastLive = live
            cache.lastTenths = tenths
            measurer.measure(text, style).also { cache.layout = it }
        } else {
            cache.layout!!
        }
        drawText(
            layout,
            topLeft = Offset(
                ((size.width - layout.size.width) / 2f).coerceAtLeast(8.dp.toPx()),
                (size.height - layout.size.height) / 2f,
            ),
        )
    }
}

@Composable
private fun ConsoleChip(
    label: String,
    active: Boolean,
    dotColor: Color?,
    onClick: () -> Unit,
    description: String,
    modifier: Modifier = Modifier,
) {
    val room = Room
    val shape = RoundedCornerShape(10.dp)
    val bg = if (active) room.amberSoft else room.raised
    val fg = if (active) room.onAmberSoft else room.ink
    val borderColor = if (active) room.amber.copy(alpha = 0.55f) else room.line
    Row(
        modifier = modifier
            .height(34.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dotColor != null) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
        Text(
            text = label,
            fontFamily = Figtree,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// The live canvas
// ---------------------------------------------------------------------------

private val GRID_DBS = floatArrayOf(12f, 6f, 0f, -6f, -12f)

@Composable
private fun LiveCanvas(
    userGains: List<Float>,
    on: Boolean,
    auto: Boolean,
    telemetry: LiveDspTelemetry,
    room: RoomColors,
    onBand: (Int, Float) -> Unit,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = remember(room.onRecordMuted) {
        TextStyle(
            fontSize = 10.sp,
            fontFamily = Figtree,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum",
            color = room.onRecordMuted,
        )
    }
    val scaleStyle = remember(room.onRecordMuted) {
        TextStyle(
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            fontFeatureSettings = "tnum",
            color = room.onRecordMuted.copy(alpha = 0.72f),
        )
    }
    val gridLayouts = remember(measurer, scaleStyle) {
        List(GRID_DBS.size) { idx ->
            val db = GRID_DBS[idx]
            measurer.measure(if (db > 0f) "+${db.toInt()}" else "${db.toInt()}", scaleStyle)
        }
    }
    val bandLayouts = remember(measurer, labelStyle) {
        List(EqSettings.BAND_COUNT) { i -> measurer.measure(EqSettings.BAND_LABELS[i], labelStyle) }
    }
    val change by rememberUpdatedState(onBand)
    val user = remember(userGains) { FloatArray(EqSettings.BAND_COUNT) { userGains.getOrElse(it) { 0f } } }
    val currentUser by rememberUpdatedState(user)
    val currentOn by rememberUpdatedState(on)
    val currentAuto by rememberUpdatedState(auto)
    val liveGains = remember { FloatArray(EqSettings.BAND_COUNT) }
    val curveYs = remember { FloatArray(EqSettings.BAND_COUNT) }
    val curvePath = remember { Path() }
    val shape = remember { RoundedCornerShape(18.dp) }

    val activeCurveColor = if (auto) Color(0xFF9DBDF0) else room.recordLive
    val liftColor = room.recordLive
    val cutColor = Color(0xFF9DBDF0)
    val recordInk = room.onRecord
    val grooveColor = room.onRecord.copy(alpha = 0.14f)
    val gridColor = room.onRecord.copy(alpha = 0.08f)
    val zeroLineColor = room.onRecord.copy(alpha = 0.18f)
    val peakDotColor = room.onRecord.copy(alpha = 0.7f)

    Box(modifier) {
        Spacer(
            Modifier
                .matchParentSize()
                .clip(shape)
                .background(room.record)
                .border(BorderStroke(1.dp, room.line.copy(alpha = 0.55f)), shape)
                .clearAndSetSemantics {}
                .pointerInput(Unit) { sliderGestures { band, db -> change(band, db) } }
                .drawWithCache {
                    val geometry = Geometry(size.width, size.height, density)
                    val columnXs = FloatArray(EqSettings.BAND_COUNT) { geometry.columnX(it) }
                    val spectrumBrush = Brush.verticalGradient(
                        listOf(
                            room.recordLive.copy(alpha = 0.52f),
                            room.recordLive.copy(alpha = 0.24f),
                            room.moss.copy(alpha = 0.12f),
                        ),
                        startY = geometry.top,
                        endY = geometry.bottom,
                    )
                    val thumbBrush = Brush.verticalGradient(
                        listOf(Color(0xFFFBF6EE), Color(0xFFD5C8B8)),
                        startY = 0f,
                        endY = geometry.thumbHalf * 2f,
                    )
                    val dashedStroke = Stroke(
                        width = 1.4f * density,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * density, 5f * density)),
                    )
                    val solidStroke = Stroke(width = 2.4f * density, cap = StrokeCap.Round)
                    val glowOuterStroke = Stroke(width = 13f * density, cap = StrokeCap.Round)
                    val glowInnerStroke = Stroke(width = 7f * density, cap = StrokeCap.Round)
                    onDrawBehind {
                        telemetry.frameTick.longValue
                        val isOn = currentOn
                        val u = currentUser
                        drawGrid(geometry, gridLayouts, gridColor, zeroLineColor)
                        drawSpectrum(geometry, telemetry, spectrumBrush, peakDotColor)
                        for (i in 0 until EqSettings.BAND_COUNT) {
                            liveGains[i] = when {
                                telemetry.live -> telemetry.effectiveGains[i]
                                isOn -> u[i]
                                else -> 0f
                            }
                        }
                        drawCurve(
                            g = geometry,
                            xs = columnXs,
                            ys = curveYs,
                            path = curvePath,
                            gains = u,
                            color = recordInk.copy(alpha = if (isOn) 0.56f else 0.25f),
                            stroke = dashedStroke,
                            glow = false,
                            glowOuterStroke = glowOuterStroke,
                            glowInnerStroke = glowInnerStroke,
                        )
                        drawCurve(
                            g = geometry,
                            xs = columnXs,
                            ys = curveYs,
                            path = curvePath,
                            gains = liveGains,
                            color = if (isOn) activeCurveColor else recordInk.copy(alpha = 0.25f),
                            stroke = solidStroke,
                            glow = isOn,
                            glowOuterStroke = glowOuterStroke,
                            glowInnerStroke = glowInnerStroke,
                        )
                        for (i in 0 until EqSettings.BAND_COUNT) {
                            drawSlider(
                                g = geometry,
                                i = i,
                                user = u[i],
                                live = liveGains[i],
                                on = isOn,
                                grooveColor = grooveColor,
                                liftColor = liftColor,
                                cutColor = cutColor,
                                thumbBrush = thumbBrush,
                                notchColor = room.record.copy(alpha = 0.55f),
                            )
                        }
                        val labelTop = size.height - geometry.labelHeight + 2f
                        for (i in 0 until EqSettings.BAND_COUNT) {
                            val layout = bandLayouts[i]
                            drawText(
                                layout,
                                topLeft = Offset(columnXs[i] - layout.size.width / 2f, labelTop),
                            )
                        }
                    }
                },
        )
        // Accessible slider overlay for TalkBack.
        Row(
            Modifier.matchParentSize().padding(start = 30.dp, end = 8.dp).semantics { isTraversalGroup = true },
        ) {
            for (i in 0 until EqSettings.BAND_COUNT) {
                val db = user[i]
                Box(
                    Modifier.weight(1f).fillMaxHeight().semantics {
                        contentDescription = bandName(EqSettings.BAND_LABELS[i])
                        stateDescription = "${if (db > 0f) "plus " else if (db < 0f) "minus " else ""}${"%.0f".format(Locale.US, abs(db))} decibels"
                        progressBarRangeInfo = ProgressBarRangeInfo(db, -MAX_DB..MAX_DB, steps = (2 * MAX_DB).toInt() - 1)
                        setProgress { target ->
                            change(i, kotlin.math.round(target).coerceIn(-MAX_DB, MAX_DB))
                            true
                        }
                    },
                )
            }
        }
    }
}

private fun bandName(label: String): String =
    if (label.endsWith("K")) "${label.dropLast(1)} kilohertz" else "$label hertz"

/** Where things go on the canvas. */
private class Geometry(val width: Float, val height: Float, density: Float) {
    val left = 30f * density
    val right = 8f * density
    val labelHeight = 18f * density
    val top = 14f * density
    val bottom = height - labelHeight - 10f * density
    val columnWidth = (width - left - right) / EqSettings.BAND_COUNT
    val thumbHalf = 6f * density

    fun columnX(i: Int) = left + (i + 0.5f) * columnWidth
    fun yFor(db: Float) = top + (1f - (db.coerceIn(-MAX_DB, MAX_DB) + MAX_DB) / (2 * MAX_DB)) * (bottom - top)
    fun dbAt(y: Float) = ((1f - ((y - top) / (bottom - top)).coerceIn(0f, 1f)) * 2 * MAX_DB - MAX_DB)
    fun columnAt(x: Float) = ((x - left) / columnWidth).toInt().coerceIn(0, EqSettings.BAND_COUNT - 1)
}

private fun DrawScope.drawGrid(
    g: Geometry,
    gridLayouts: List<TextLayoutResult>,
    gridColor: Color,
    zeroLineColor: Color,
) {
    for (idx in GRID_DBS.indices) {
        val db = GRID_DBS[idx]
        val y = g.yFor(db)
        drawLine(
            color = if (db == 0f) zeroLineColor else gridColor,
            start = Offset(g.left, y),
            end = Offset(g.width - g.right, y),
            strokeWidth = if (db == 0f) 1.5f else 1f,
        )
        val label = gridLayouts[idx]
        drawText(label, topLeft = Offset(5.dp.toPx(), y - label.size.height / 2f))
    }
}

private fun DrawScope.drawSpectrum(
    g: Geometry,
    t: LiveDspTelemetry,
    brush: Brush,
    peakDotColor: Color,
) {
    val bars = t.bars.size
    val gap = 2f * density
    val w = (g.width - g.left - g.right - gap * (bars - 1)) / bars
    val span = g.bottom - g.top
    val corner = CornerRadius(w * 0.35f)
    for (i in 0 until bars) {
        val x = g.left + i * (w + gap)
        val h = t.bars[i].coerceIn(0f, 1f) * span
        if (h > 0.5f) {
            drawRoundRect(brush, Offset(x, g.bottom - h), Size(w, h), cornerRadius = corner)
        }
        val peak = t.peaks[i].coerceIn(0f, 1f)
        if (peak > 0.01f) {
            drawRoundRect(
                peakDotColor,
                Offset(x, g.bottom - peak * span - 2f * density),
                Size(w, 1.5f * density),
                cornerRadius = CornerRadius(density),
            )
        }
    }
}

private fun DrawScope.drawCurve(
    g: Geometry,
    xs: FloatArray,
    ys: FloatArray,
    path: Path,
    gains: FloatArray,
    color: Color,
    stroke: Stroke,
    glow: Boolean,
    glowOuterStroke: Stroke,
    glowInnerStroke: Stroke,
) {
    for (i in gains.indices) {
        ys[i] = g.yFor(gains[i])
    }
    path.reset()
    path.moveTo(xs[0], ys[0])
    for (i in 0 until gains.size - 1) {
        val i0 = (i - 1).coerceAtLeast(0)
        val i3 = (i + 2).coerceAtMost(gains.size - 1)
        path.cubicTo(
            xs[i] + (xs[i + 1] - xs[i0]) / 6f, ys[i] + (ys[i + 1] - ys[i0]) / 6f,
            xs[i + 1] - (xs[i3] - xs[i]) / 6f, ys[i + 1] - (ys[i3] - ys[i]) / 6f,
            xs[i + 1], ys[i + 1],
        )
    }
    if (glow) {
        drawPath(path, color.copy(alpha = 0.12f), style = glowOuterStroke)
        drawPath(path, color.copy(alpha = 0.24f), style = glowInnerStroke)
    }
    drawPath(path, color, style = stroke)
}

private fun DrawScope.drawSlider(
    g: Geometry,
    i: Int,
    user: Float,
    live: Float,
    on: Boolean,
    grooveColor: Color,
    liftColor: Color,
    cutColor: Color,
    thumbBrush: Brush,
    notchColor: Color,
) {
    val cx = g.columnX(i)
    val groove = (g.columnWidth * 0.14f).coerceIn(3f * density, 5f * density)
    drawRoundRect(
        grooveColor,
        topLeft = Offset(cx - groove / 2, g.top - 2f),
        size = Size(groove, g.bottom - g.top + 4f),
        cornerRadius = CornerRadius(groove / 2),
    )
    val userY = g.yFor(user)
    val liveY = g.yFor(live)
    val delta = live - user
    if (on && abs(delta) > 0.05f) {
        val color = if (delta > 0) liftColor else cutColor
        drawLine(color.copy(alpha = 0.30f), Offset(cx, userY), Offset(cx, liveY), strokeWidth = groove * 2.1f, cap = StrokeCap.Round)
        drawLine(color, Offset(cx, userY), Offset(cx, liveY), strokeWidth = groove * 0.85f, cap = StrokeCap.Round)
    }
    val thumbW = (g.columnWidth * 0.58f).coerceAtMost(22f * density)
    if (on && abs(delta) > 0.05f) {
        val ghost = if (delta >= 0f) liftColor else cutColor
        drawRoundRect(
            ghost.copy(alpha = 0.28f),
            topLeft = Offset(cx - thumbW / 2 - 3f, liveY - g.thumbHalf - 2f),
            size = Size(thumbW + 6f, g.thumbHalf * 2 + 4f),
            cornerRadius = CornerRadius(6f * density),
        )
        drawRoundRect(
            ghost,
            topLeft = Offset(cx - thumbW / 2, liveY - 1.5f * density),
            size = Size(thumbW, 3f * density),
            cornerRadius = CornerRadius(1.5f * density),
        )
    }
    translate(left = cx - thumbW / 2, top = userY - g.thumbHalf) {
        drawRoundRect(
            thumbBrush,
            topLeft = Offset.Zero,
            size = Size(thumbW, g.thumbHalf * 2),
            cornerRadius = CornerRadius(6f * density),
            alpha = if (on) 1f else 0.42f,
        )
    }
    drawLine(
        notchColor,
        Offset(cx - thumbW / 2 + 5f * density, userY),
        Offset(cx + thumbW / 2 - 5f * density, userY),
        strokeWidth = 1.6f * density,
        cap = StrokeCap.Round,
    )
}

private suspend fun PointerInputScope.sliderGestures(onChange: (band: Int, db: Float) -> Unit) {
    var lastTapUp: Long? = null
    var lastTap = Offset.Zero
    awaitEachGesture {
        val g = Geometry(size.width.toFloat(), size.height.toFloat(), density)
        val down = awaitFirstDown(requireUnconsumed = false)
        val band = g.columnAt(down.position.x)
        val drag = awaitVerticalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() }
        if (drag != null) {
            lastTapUp = null
            onChange(band, snap(g.dbAt(drag.position.y)))
            verticalDrag(drag.id) { c ->
                c.consume()
                onChange(band, snap(g.dbAt(c.position.y)))
            }
            return@awaitEachGesture
        }
        val up = currentEvent.changes.firstOrNull { it.id == down.id }
        if (up == null || up.pressed || up.isConsumed) return@awaitEachGesture
        up.consume()
        val again = lastTapUp?.let { up.uptimeMillis - it < viewConfiguration.doubleTapTimeoutMillis } == true
        if (again && (down.position - lastTap).getDistance() < 32.dp.toPx()) {
            lastTapUp = null
            onChange(band, 0f)
        } else {
            lastTapUp = up.uptimeMillis
            lastTap = down.position
            onChange(band, snap(g.dbAt(down.position.y)))
        }
    }
}

private fun snap(db: Float): Float =
    ((db / 0.5f).roundToInt() * 0.5f).let { if (abs(it) < 0.25f) 0f else it }.coerceIn(-MAX_DB, MAX_DB)

private fun fmtDb(v: Float): String = when {
    abs(v) < 0.05f -> "0.0 dB"
    v > 0 -> "+${"%.1f".format(Locale.US, v)} dB"
    else -> "−${"%.1f".format(Locale.US, -v)} dB"
}

private const val MAX_DB = EqSettings.MAX_GAIN_DB
