package com.harmony.feature.equalizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.harmony.clarity.rememberSessionBypassed
import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.EqClarity
import com.harmony.core.model.EqSettings
import com.harmony.core.model.StudioSession
import com.harmony.core.ui.component.EditorialPalette
import com.harmony.core.ui.component.EditorialSwitch
import com.harmony.core.ui.theme.Figtree
import com.harmony.core.ui.theme.Room
import com.harmony.core.ui.theme.RoomColors
import com.harmony.core.ui.theme.RoomType
import com.harmony.domain.playback.ClarityLive
import com.harmony.domain.playback.EqStatus
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Legacy card entry kept for compatibility; delegates to [ClarityModalContent]
 * inside a Listening Room surface.
 */
@Composable
internal fun ClarityLiveCard(
    eq: EqSettings,
    status: EqStatus,
    onToggle: () -> Unit,
    onIntensity: (Float) -> Unit,
    onBalance: (Float) -> Unit,
    onStudio: (ClarityStudio) -> Unit,
    receiver: String?,
    palette: EditorialPalette,
) {
    val room = Room
    val on = eq.enabled && eq.clarity && !status.bitPerfect
    var editor by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(room.surface)
            .border(1.dp, if (on) room.amber.copy(alpha = 0.5f) else room.line, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (eq.studio.classic) "Clarity Classic" else "Clarity · ${eq.studio.mode.name}",
                    style = RoomType.nameM,
                    color = room.ink,
                )
                Text(
                    when {
                        status.bitPerfect -> "Off while bit-perfect"
                        receiver != null -> "Playing on $receiver"
                        on -> "Adaptive balance while you listen"
                        else -> "Off · restores detail automatically"
                    },
                    style = RoomType.bodySmall,
                    color = room.muted,
                )
            }
            EditorialSwitch(on, { if (!status.bitPerfect) onToggle() }, palette)
        }
        if (on) {
            ClarityModalContent(
                eq = eq,
                status = status,
                onIntensity = onIntensity,
                onBalance = onBalance,
                onStudio = onStudio,
                onOpenStudio = {
                    if (eq.studio.classic) onStudio(eq.studio.copy(classic = false))
                    editor = true
                },
                receiver = receiver,
            )
        }
    }
    if (editor && !eq.studio.classic) {
        StudioDialog(eq, on, status.bitPerfect, receiver, palette, onStudio) { editor = false }
    }
}

/**
 * Rich Listening Room content inside the zoomed-in Clarity window.
 */
@Composable
internal fun ClarityModalContent(
    eq: EqSettings,
    status: EqStatus,
    onIntensity: (Float) -> Unit,
    onBalance: (Float) -> Unit,
    onStudio: (ClarityStudio) -> Unit,
    onOpenStudio: () -> Unit,
    receiver: String?,
) {
    val room = Room
    val on = eq.enabled && eq.clarity && !status.bitPerfect
    val classic = eq.studio.classic
    val session = rememberSessionBypassed()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Guard / status notices.
        if (status.bitPerfect) {
            NoticeBanner(
                text = "Paused while Bit-perfect USB is active — the DAC receives the file untouched.",
                room = room,
            )
        } else if (receiver != null) {
            NoticeBanner(
                text = "Playing on $receiver · adjust Clarity directly on the receiver.",
                room = room,
            )
        }

        if (session) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(room.amberSoft)
                    .border(1.dp, room.amber.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) {
                        if (StudioSession.bypassed) StudioSession.toggle()
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag("eq_clarity_restore_session"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Session bypassed",
                    style = RoomType.labelSmall,
                    color = room.onAmberSoft,
                )
                Text(
                    "Restore",
                    style = RoomType.labelSmall,
                    color = room.amberText,
                )
            }
        }

        // Studio vs Classic segmented selector.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(room.raised)
                .border(1.dp, room.line, RoundedCornerShape(14.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EngineSegment(
                label = "Studio · 40-band",
                selected = !classic,
                onClick = { if (classic) onStudio(eq.studio.copy(classic = false)) },
                room = room,
                modifier = Modifier.weight(1f).testTag("eq_clarity_mode_studio"),
            )
            EngineSegment(
                label = "Classic · 24-band",
                selected = classic,
                onClick = { if (!classic) onStudio(eq.studio.copy(classic = true)) },
                room = room,
                modifier = Modifier.weight(1f).testTag("eq_clarity_mode_classic"),
            )
        }

        if (!classic) {
            // Mode badge + state line.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    !on -> room.faint
                                    session -> room.slate
                                    eq.studio.bypass -> room.muted
                                    !eq.studio.hasCorrection -> room.muted
                                    else -> room.moss
                                },
                            ),
                    )
                    Text(
                        when {
                            !on -> "Standby"
                            session -> "Session bypassed"
                            eq.studio.bypass -> "Matched bypass · running"
                            !eq.studio.hasCorrection -> "Neutral · raise Recover or Tame"
                            else -> "Active · ${eq.studio.mode.name}"
                        },
                        style = RoomType.caption,
                        color = room.ink,
                    )
                }
                Text(
                    eq.studio.mode.name.uppercase(Locale.ROOT),
                    style = RoomType.micro,
                    color = room.amberText,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(room.amberSoft)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }

            // Three crisp metric tiles.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ClarityMetricTile(
                    label = "RECOVER",
                    value = "${eq.studio.recover.roundToInt()}%",
                    accent = room.amberText,
                    room = room,
                    modifier = Modifier.weight(1f),
                )
                ClarityMetricTile(
                    label = "TAME",
                    value = "${eq.studio.tame.roundToInt()}%",
                    accent = room.slate,
                    room = room,
                    modifier = Modifier.weight(1f),
                )
                ClarityMetricTile(
                    label = "BOOST (dB)",
                    value = "${if (eq.studio.boostDb > 0f) "+" else ""}${"%.1f".format(Locale.US, eq.studio.boostDb)}".replace('-', '−'),
                    accent = room.ink,
                    room = room,
                    modifier = Modifier.weight(1f),
                )
            }

            // Primary action: open full Clarity Studio editor.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (on && receiver == null) room.amber else room.raised)
                    .clickable(enabled = receiver == null, role = Role.Button, onClick = onOpenStudio)
                    .testTag("eq_open_studio"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = if (on && receiver == null) room.onAmber else room.muted,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    text = "Open Clarity Studio",
                    style = RoomType.label,
                    color = if (on && receiver == null) room.onAmber else room.muted,
                )
            }

            Text(
                "40 linked perceptual bands, Standard / Live / Master modes, A–B range handles, loudness-matched bypass, and optional WAV sidechain analysis.",
                style = RoomType.bodySmall,
                color = room.muted,
            )
        } else {
            // Classic 24-band live view and direct sliders.
            ClarityLiveView(
                room = room,
                active = on,
                modifier = Modifier.fillMaxWidth().height(176.dp),
            )

            LabeledSlider(
                label = "Intensity",
                formatValue = { "${(it * 100).roundToInt()}%" },
                value = eq.clarityIntensity,
                range = 0f..1f,
                onChange = onIntensity,
                room = room,
            )
            LabeledSlider(
                label = "Balance",
                formatValue = {
                    when {
                        it < -0.05f -> "Smoother"
                        it > 0.05f -> "More detail"
                        else -> "Even"
                    }
                },
                value = eq.clarityBalance,
                range = -1f..1f,
                onChange = onBalance,
                room = room,
            )

            var howItWorks by remember { mutableStateOf(false) }
            Text(
                if (howItWorks) "Hide how it works" else "How Clarity Classic works",
                style = RoomType.labelSmall,
                color = room.amberText,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { howItWorks = !howItWorks }
                    .padding(vertical = 4.dp),
            )
            if (howItWorks) {
                Text(
                    "Clarity Classic listens about 190 times a second in 24 perceptual bands (40 Hz to 16 kHz). " +
                        "Sounds covered by louder neighbours come forward gently, harsh resonances are held back, " +
                        "and overall loudness stays matched. Zero extra latency.",
                    style = RoomType.bodySmall,
                    color = room.muted,
                )
            }
        }
    }
}

@Composable
private fun EngineSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    room: RoomColors,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(shape)
            .background(if (selected) room.surface else Color.Transparent)
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) room.amber.copy(alpha = 0.45f) else Color.Transparent,
                shape = shape,
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = RoomType.micro,
            color = if (selected) room.amberText else room.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ClarityMetricTile(
    label: String,
    value: String,
    accent: Color,
    room: RoomColors,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(room.raised)
            .border(1.dp, room.line, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = label,
            style = RoomType.micro,
            color = room.muted,
            letterSpacing = 0.8.sp,
        )
        Text(
            text = value,
            style = RoomType.nameL.copy(fontFeatureSettings = "tnum"),
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun NoticeBanner(text: String, room: RoomColors) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(room.raised)
            .border(1.dp, room.line, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            Icons.Rounded.AutoAwesome,
            contentDescription = null,
            tint = room.muted,
            modifier = Modifier.size(16.dp),
        )
        Text(text, style = RoomType.bodySmall, color = room.muted)
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    formatValue: (Float) -> String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    room: RoomColors,
) {
    var dragging by remember { mutableFloatStateOf(Float.NaN) }
    val shown = if (dragging.isNaN()) value else dragging
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = RoomType.labelSmall, color = room.ink, modifier = Modifier.weight(1f))
            Text(
                formatValue(shown),
                style = RoomType.caption,
                color = room.amberText,
            )
        }
        Slider(
            value = shown,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                if (!dragging.isNaN()) onChange(dragging)
                dragging = Float.NaN
            },
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = room.amber,
                activeTrackColor = room.amber,
                inactiveTrackColor = room.line,
            ),
        )
    }
}

private class ClarityCaptionCache {
    var lastTenths: Int = Int.MIN_VALUE
    var layout: TextLayoutResult? = null
}

/** The 24-band live view, styled on the Listening Room's dark record well. */
@Composable
private fun ClarityLiveView(room: RoomColors, active: Boolean, modifier: Modifier) {
    val n = EqClarity.BAND_COUNT
    val response = remember { FloatArray(n) }
    val levels = remember { FloatArray(n) }
    val masks = remember { FloatArray(n) }
    val mask = remember { Path() }
    var frame by remember { mutableLongStateOf(0L) }
    var outputDb by remember { mutableFloatStateOf(Float.NaN) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, active) {
        if (!active) {
            outputDb = Float.NaN
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                withFrameNanos { now ->
                    outputDb = ClarityLive.poll(response, levels, masks)
                    frame = now
                }
            }
        }
    }
    val measurer = rememberTextMeasurer()
    val labelStyle = remember(room.onRecordMuted) {
        TextStyle(
            fontSize = 10.sp,
            fontFamily = Figtree,
            fontFeatureSettings = "tnum",
            color = room.onRecordMuted,
        )
    }
    val labelLayouts = remember(measurer, labelStyle) {
        List(n) { k -> if (k % 4 == 0) measurer.measure(EqClarity.label(k), labelStyle) else null }
    }
    val waitingLayout = remember(measurer, labelStyle) {
        measurer.measure(if (active) "waiting for music" else "paused", labelStyle)
    }
    val captionCache = remember(measurer, labelStyle) { ClarityCaptionCache() }

    val recoverColor = room.recordLive
    val tameColor = Color(0xFF9DBDF0)
    val recordInk = room.onRecord

    Canvas(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(room.record)
            .border(1.dp, room.line.copy(alpha = 0.55f), RoundedCornerShape(16.dp)),
    ) {
        frame
        val labelSpace = 18.dp.toPx()
        val curveHeight = size.height * 0.34f
        val barsTop = curveHeight + 8.dp.toPx()
        val barsBottom = size.height - labelSpace
        val column = size.width / n
        val playing = active && !outputDb.isNaN()

        val mid = curveHeight / 2f + 2.dp.toPx()
        drawLine(recordInk.copy(alpha = 0.14f), Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1f)
        for (k in 0 until n) {
            val db = if (playing) response[k].coerceIn(-8f, 8f) else 0f
            val h = db / 8f * (curveHeight / 2f - 4.dp.toPx())
            val x = k * column + column * 0.22f
            val w = column * 0.56f
            if (h > 0f) {
                drawRoundRect(recoverColor, Offset(x, mid - h), Size(w, h), CornerRadius(3f))
            } else if (h < 0f) {
                drawRoundRect(tameColor, Offset(x, mid), Size(w, -h), CornerRadius(3f))
            }
        }

        fun yOf(db: Float): Float {
            val t = ((db + 72f) / 72f).coerceIn(0f, 1f)
            return barsBottom - t * (barsBottom - barsTop)
        }
        mask.reset()
        for (k in 0 until n) {
            val level = if (playing) levels[k] else -200f
            val covered = playing && level < masks[k]
            val top = yOf(level)
            val x = k * column + column * 0.16f
            drawRoundRect(
                color = (if (covered) room.onRecordMuted else recoverColor).copy(alpha = if (covered) 0.3f else 0.72f),
                topLeft = Offset(x, top),
                size = Size(column * 0.68f, (barsBottom - top).coerceAtLeast(0f)),
                cornerRadius = CornerRadius(2f),
            )
            if (playing) {
                val y = yOf(masks[k])
                val cx = k * column + column / 2f
                if (k == 0) mask.moveTo(cx, y) else mask.lineTo(cx, y)
            }
        }
        if (playing) drawPath(mask, recordInk.copy(alpha = 0.7f), style = Stroke(width = 1.5.dp.toPx()))

        for (k in 0 until n step 4) {
            labelLayouts[k]?.let {
                drawText(it, topLeft = Offset(k * column + 2.dp.toPx(), barsBottom + 3.dp.toPx()))
            }
        }
        val captionLayout = if (playing) {
            val tenths = if (outputDb.isFinite()) (outputDb * 10f).roundToInt() else 0
            if (captionCache.layout == null || captionCache.lastTenths != tenths) {
                captionCache.lastTenths = tenths
                captionCache.layout = measurer.measure("level ${"%+.1f".format(Locale.US, outputDb)} dB", labelStyle)
            }
            captionCache.layout!!
        } else {
            waitingLayout
        }
        drawText(captionLayout, topLeft = Offset(8.dp.toPx(), 4.dp.toPx()))
    }
}
