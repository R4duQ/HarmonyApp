package com.harmony.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.dsp.ClarityPreset
import com.harmony.desktop.dsp.ClaritySettings
import com.harmony.desktop.dsp.WinampEqDesign
import com.harmony.desktop.engine.EngineStatus
import com.harmony.desktop.engine.EqConfig
import com.harmony.desktop.engine.SpectrumTap
import com.harmony.desktop.engine.ToneDesign
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Equalizer (Figma "Equalizer"): the live analyzer over the ten Winamp bands,
 * and the settings under them. A setting's cell opens its controls in place.
 */

private val BAND_LABELS = listOf("60", "170", "310", "600", "1k", "3k", "6k", "12k", "14k", "16k")
private const val TOP_DB = -6f
private const val BOTTOM_DB = -78f

private enum class EqCell(val label: String) { PRESET("Preset"), TONE("Bass / Treble"), WIDTH("Stereo width"), LEVEL("Even volume"), CLARITY("Clarity") }

@Composable
fun EqualizerPage(app: DesktopApp) {
    val c = LocalHarmonyColors.current
    val settings by app.settingsFlow.collectAsState()
    val engine by app.player.engineState.collectAsState()
    val eq = settings.eq
    val playing = engine.status == EngineStatus.PLAYING
    var open by remember { mutableStateOf<EqCell?>(null) }
    ScrollPage(Modifier.testTag("eq_page")) {
        PageTop("Playback", "Equalizer") {
            Mono(if (eq.enabled) "Sound shaping on" else "Sound shaping off", if (eq.enabled) c.accent else c.muted)
            HarmonySwitch(eq.enabled, { app.setEq(eq.copy(enabled = it)) }, Modifier.testTag("eq_on"))
        }
        SurfaceCard(Modifier.padding(top = 33.dp).fillMaxWidth(), padding = PaddingValues(start = 26.dp, end = 26.dp, top = 22.dp, bottom = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Mono("Live analyzer", c.accent, Modifier.weight(1f))
                Mono("Output", c.ink)
                Mono("/", c.muted, Modifier.padding(horizontal = 18.dp))
                Mono("Input", c.muted, Modifier.padding(end = 50.dp))
            }
            Analyzer(app, playing, Modifier.padding(top = 30.dp).fillMaxWidth().height(110.dp))
            Bands(app, eq, Modifier.padding(top = 26.dp))
            Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Mono("Frequency", c.ink)
                Mono("/", c.muted, Modifier.padding(horizontal = 12.dp))
                Mono("Hz", c.ink, upper = false)
                Spacer(Modifier.weight(1f))
                PillButton("Reset bands", { app.setEq(eq.copy(winampGainsDb = List(10) { 0f }, winampPreampDb = 0f)) }, kind = PillKind.Surface, height = 34.dp, tag = "eq_reset")
            }
        }
        SurfaceCard(Modifier.padding(top = 20.dp).fillMaxWidth(), padding = PaddingValues(start = 24.dp, end = 24.dp, top = 26.dp, bottom = 15.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                EqCell.entries.forEach { cell ->
                    SettingCell(cell.label, valueOf(cell, eq), open == cell, Modifier.weight(1f).testTag("eq_cell_${cell.name.lowercase()}")) {
                        open = if (open == cell) null else cell
                    }
                }
            }
            AnimatedVisibility(open != null) {
                Column(Modifier.padding(top = 22.dp)) {
                    when (open) {
                        EqCell.PRESET -> PresetEditor(app, eq)
                        EqCell.TONE -> {
                            ToneRow("Bass", "%+.1f dB".format(eq.bassDb), eq.bassDb, -ToneDesign.MAX_DB..ToneDesign.MAX_DB, "tone_bass") {
                                app.setEq(eq.copy(enabled = true, bassDb = (it * 2).roundToInt() / 2f))
                            }
                            ToneRow("Treble", "%+.1f dB".format(eq.trebleDb), eq.trebleDb, -ToneDesign.MAX_DB..ToneDesign.MAX_DB, "tone_treble") {
                                app.setEq(eq.copy(enabled = true, trebleDb = (it * 2).roundToInt() / 2f))
                            }
                        }
                        EqCell.WIDTH -> ToneRow("Stereo width", widthText(eq.width), eq.width, 0f..2f, "tone_width") {
                            app.setEq(eq.copy(enabled = true, width = (it * 20).roundToInt() / 20f))
                        }
                        EqCell.LEVEL -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Brings quiet songs up and loud ones down, slowly, so you don't reach for the volume.",
                                fontSize = 15.sp, color = c.muted, modifier = Modifier.weight(1f),
                            )
                            if (eq.leveling && eq.enabled) LevelingNow(app)
                            HarmonySwitch(eq.leveling, { app.setEq(eq.copy(enabled = eq.enabled || it, leveling = it)) }, Modifier.padding(start = 16.dp).testTag("tone_leveling"))
                        }
                        EqCell.CLARITY -> ClarityEditor(app, eq)
                        null -> {}
                    }
                }
            }
            Row(Modifier.padding(top = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                HoldToCompare(app, eq.enabled)
                Spacer(Modifier.width(12.dp))
                if (eq.bassDb != 0f || eq.trebleDb != 0f || eq.width != 1f) {
                    PillButton("Reset tone", { app.setEq(eq.copy(bassDb = 0f, trebleDb = 0f, width = 1f)) }, kind = PillKind.Surface, tag = "tone_reset")
                }
            }
        }
    }
}

private fun widthText(w: Float) = if (w <= 0.005f) "Mono" else "${(w * 100).roundToInt()}%"

private fun presetName(eq: EqConfig): String =
    WinampEqDesign.PRESETS.firstOrNull { (_, v) -> eq.winampPreampDb == v.first && eq.winampGainsDb == v.second }?.first
        ?: if (eq.winampPreampDb == 0f && eq.winampGainsDb.all { it == 0f }) "Flat" else "Custom"

private fun dbText(v: Float): String {
    val r = (v * 2).roundToInt() / 2f
    val s = if (r == r.roundToInt().toFloat()) "${r.roundToInt()}" else "%.1f".format(r)
    return if (r > 0) "+$s" else s
}

private fun valueOf(cell: EqCell, eq: EqConfig): String = when (cell) {
    EqCell.PRESET -> presetName(eq)
    EqCell.TONE -> "${dbText(eq.bassDb)} / ${dbText(eq.trebleDb)} dB"
    EqCell.WIDTH -> widthText(eq.width)
    EqCell.LEVEL -> if (eq.leveling) "On" else "Off"
    EqCell.CLARITY -> if (!eq.clarity) "Off" else if (eq.studio.classic) "Classic" else eq.studio.mode.name
}

/** PRESET / Rock, with the line under it: a click opens its controls. */
@Composable
private fun SettingCell(label: String, value: String, open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalHarmonyColors.current
    Column(modifier.clip(RoundedCornerShape(4.dp)).hoverClick(onClick)) {
        Mono(label, if (open) c.accent else c.muted)
        Text(value, fontSize = 20.sp, color = c.ink, maxLines = 1, modifier = Modifier.padding(top = 10.dp))
        HLine(Modifier.padding(top = 16.dp), color = if (open) c.accent else c.line)
    }
}

/**
 * The music as it is heard, live: grey bars for how it came in and accent
 * bars, in front, for what the sound shaping made of it.
 */
@Composable
internal fun Analyzer(app: DesktopApp, playing: Boolean, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val bands = SpectrumTap.BANDS
    val after = remember { FloatArray(bands) { BOTTOM_DB } }
    val before = remember { FloatArray(bands) { BOTTOM_DB } }
    val frame = remember { mutableIntStateOf(0) }
    LaunchedEffect(playing) {
        var last = -1L
        var settled = false
        while (playing || !settled) {
            withFrameMillis { now ->
                val dt = if (last < 0) 0.033f else ((now - last).coerceIn(0, 200)) / 1000f
                if (last < 0 || now - last >= 33) {
                    last = now
                    val f = if (playing) app.engine.spectrum() else null
                    settled = true
                    for (b in 0 until bands) {
                        val a = f?.after?.getOrNull(b) ?: BOTTOM_DB
                        val i = f?.before?.getOrNull(b) ?: BOTTOM_DB
                        // Up at once, down gently, like a meter.
                        after[b] = if (a > after[b]) a else maxOf(a, after[b] - 48f * dt)
                        before[b] = if (i > before[b]) i else maxOf(i, before[b] - 48f * dt)
                        if (after[b] > BOTTOM_DB + 0.5f || before[b] > BOTTOM_DB + 0.5f) settled = false
                    }
                    frame.intValue++
                }
            }
        }
    }
    Canvas(modifier.testTag("eq_visualizer")) {
        frame.intValue // redraws with each analyzer frame
        val h = size.height - 9.dp.toPx()
        val step = size.width / bands
        val bar = (step * 0.62f).coerceAtLeast(2f)
        fun top(db: Float) = h * (1f - ((db - BOTTOM_DB) / (TOP_DB - BOTTOM_DB)).coerceIn(0f, 1f))
        val floor = 6.dp.toPx()
        for (b in 0 until bands) {
            val x = b * step + (step - bar) / 2
            val tIn = minOf(top(before[b]), h - floor)
            val tOut = minOf(top(after[b]), h - floor)
            drawRoundRect(c.waveRest, Offset(x, tIn), Size(bar, h - tIn), CornerRadius(1.5f))
            // Silence shows as the grey floor alone; the accent only once there's music.
            if (after[b] > BOTTOM_DB + 0.5f) drawRoundRect(c.accent, Offset(x, tOut), Size(bar, h - tOut), CornerRadius(1.5f))
        }
        drawLine(c.line, Offset(0f, h + 8.dp.toPx()), Offset(size.width, h + 8.dp.toPx()), strokeWidth = 1.dp.toPx())
    }
}

/** The preamp and the ten bands, as vertical sliders: dB on top, the band under. */
@Composable
internal fun Bands(app: DesktopApp, eq: EqConfig, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        BandSlider("pre", eq.winampPreampDb, eq.enabled, Modifier.weight(1f), "eq_band_pre") { app.setEq(eq.copy(enabled = true, winampPreampDb = it)) }
        Box(Modifier.padding(top = 28.dp).width(1.dp).height(120.dp).background(c.line))
        BAND_LABELS.forEachIndexed { i, label ->
            BandSlider(label, eq.winampGainsDb.getOrElse(i) { 0f }, eq.enabled, Modifier.weight(1f), "eq_band_$i") { v ->
                app.setEq(eq.copy(enabled = true, winampGainsDb = eq.winampGainsDb.toMutableList().also { it[i] = v }))
            }
        }
    }
}

/**
 * One band: a thin track, the accent filled up from the bottom to the dark
 * thumb. Drag or click to set; double-click to centre.
 */
@Composable
private fun BandSlider(label: String, value: Float, lit: Boolean, modifier: Modifier, tag: String, onChange: (Float) -> Unit) {
    val c = LocalHarmonyColors.current
    val change by rememberUpdatedState(onChange)
    val max = WinampEqDesign.MAX_DB
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Mono("${dbText(value)} dB", if (lit) c.ink else c.muted, upper = false)
        Canvas(
            Modifier
                .padding(top = 12.dp)
                .width(36.dp)
                .height(132.dp)
                .hoverable(hover)
                .pointerHoverIcon(PointerIcon.Hand)
                .testTag(tag)
                .pointerInput(Unit) {
                    val pad = 12.dp.toPx()
                    fun at(y: Float) = (((1f - (y - pad) / (size.height - 2 * pad)) * 2f - 1f).coerceIn(-1f, 1f) * max * 2f).roundToInt() / 2f
                    detectTapGestures(onDoubleTap = { change(0f) }, onTap = { change(at(it.y)) })
                }
                .pointerInput(Unit) {
                    val pad = 12.dp.toPx()
                    detectVerticalDragGestures { ch, _ ->
                        ch.consume()
                        change((((1f - (ch.position.y - pad) / (size.height - 2 * pad)) * 2f - 1f).coerceIn(-1f, 1f) * max * 2f).roundToInt() / 2f)
                    }
                },
        ) {
            val pad = 12.dp.toPx()
            val cx = size.width / 2
            val bottom = size.height - pad
            val y = pad + (size.height - 2 * pad) * (1f - (value / max + 1f) / 2f)
            val track = 3.dp.toPx()
            drawLine(c.waveRest, Offset(cx, pad), Offset(cx, bottom), strokeWidth = track, cap = StrokeCap.Round)
            drawLine(if (lit) c.accent else c.muted, Offset(cx, y), Offset(cx, bottom), strokeWidth = track, cap = StrokeCap.Round)
            // 0 dB.
            drawLine(c.muted.copy(alpha = 0.5f), Offset(cx - 7.dp.toPx(), size.height / 2), Offset(cx - 3.dp.toPx(), size.height / 2), strokeWidth = 1.dp.toPx())
            val r = 9.dp.toPx()
            drawCircle(c.primary, r, Offset(cx, y))
            if (hovered) drawCircle(c.accent, r + 3.dp.toPx(), Offset(cx, y), style = Stroke(1.5.dp.toPx()))
        }
        Mono(label, c.muted, Modifier.padding(top = 12.dp), upper = false)
    }
}

/** A horizontal control in the settings card: name, slider, value. */
@Composable
private fun ToneRow(title: String, value: String, v: Float, range: ClosedFloatingPointRange<Float>, tag: String, onChange: (Float) -> Unit) {
    val c = LocalHarmonyColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = c.ink, modifier = Modifier.width(130.dp))
        HSlider(v, onChange, Modifier.weight(1f).height(28.dp).testTag(tag), range, listOf(c.accent, c.accent), bipolar = range.start < 0f || tag == "tone_width")
        Text(value, fontSize = 15.sp, color = c.ink, modifier = Modifier.padding(start = 16.dp).width(90.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PresetEditor(app: DesktopApp, eq: EqConfig) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WinampEqDesign.PRESETS.forEach { (name, values) ->
            val (preamp, gains) = values
            val on = eq.winampPreampDb == preamp && eq.winampGainsDb == gains
            PillButton(name, { app.setEq(eq.copy(enabled = true, winampPreampDb = preamp, winampGainsDb = gains.toList())) }, kind = if (on) PillKind.Primary else PillKind.Surface, height = 36.dp, tag = "preset_$name")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClarityEditor(app: DesktopApp, eq: EqConfig) {
    val c = LocalHarmonyColors.current
    val s = eq.claritySettings
    var open by remember { mutableStateOf(false) }
    val available = com.harmony.desktop.dsp.WindowsClarity.available
    val session = com.harmony.clarity.rememberSessionBypassed()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "A model of human hearing brings out what's covered up and holds back what pushes forward.",
            fontSize = 15.sp, color = c.muted, modifier = Modifier.weight(1f),
        )
        HarmonySwitch(eq.clarity, { app.setEq(eq.copy(enabled = eq.enabled || it, clarity = it)) }, Modifier.padding(start = 16.dp).testTag("clarity_on"))
    }
    if (!eq.clarity) return
    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (session) PillButton("Session Bypassed · Restore", {
            if (com.harmony.core.model.StudioSession.bypassed) com.harmony.core.model.StudioSession.toggle()
        }, kind = PillKind.Primary, height = 38.dp, tag = "clarity_restore_session")
        if (available) {
            PillButton(if (eq.studio.classic) "Use Clarity Studio" else "Open Clarity Studio", {
                if (eq.studio.classic) app.setEq(eq.copy(studio = eq.studio.copy(classic = false)))
                open = true
            }, kind = PillKind.Primary, height = 38.dp, tag = "clarity_open")
        } else Text("Studio DLL unavailable · use Classic", color = c.muted, fontSize = 13.sp)
        if (!eq.studio.classic) {
            PillButton("Use Classic", { app.setEq(eq.copy(studio = eq.studio.copy(classic = true))) },
                kind = PillKind.Surface, height = 38.dp, tag = "clarity_classic")
        }
    }
    if (!eq.studio.classic) {
        val studio = eq.studio
        val mode = when {
            session -> "Session Bypassed"
            studio.bypass -> "Bypass"
            !studio.hasCorrection -> "Neutral"
            else -> studio.mode.name
        }
        Text("$mode  ·  Recover ${studio.recover.roundToInt()}%  ·  Tame ${studio.tame.roundToInt()}%  ·  Boost ${studio.boostDb} dB",
            fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 10.dp))
        if (open) StudioWindow(app, studio, c.dark) { open = false }
        return
    }
    val current = ClarityPreset.matching(s)
    FlowRow(Modifier.padding(top = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ClarityPreset.entries.forEach { p ->
            PillButton(p.label, { app.setEq(eq.copy(claritySettings = p.settings.copy(boostDb = s.boostDb))) }, kind = if (p == current) PillKind.Primary else PillKind.Surface, height = 36.dp, tag = "clarity_${p.name.lowercase()}")
        }
    }
    ToneRow("Recover", "${(s.recover * 100).roundToInt()}%", s.recover, 0f..1f, "clarity_recover") { app.setEq(eq.copy(claritySettings = s.copy(recover = (it * 100).roundToInt() / 100f))) }
    ToneRow("Tame", "${(s.tame * 100).roundToInt()}%", s.tame, 0f..1f, "clarity_tame") { app.setEq(eq.copy(claritySettings = s.copy(tame = (it * 100).roundToInt() / 100f))) }
    ToneRow("Bias", lean(s.bias, "Even", "Tame", "Recover"), s.bias, -1f..1f, "clarity_bias") { app.setEq(eq.copy(claritySettings = s.copy(bias = (it * 100).roundToInt() / 100f))) }
    ToneRow("Brighten", lean(s.brighten, "Neutral", "Darker", "Brighter"), s.brighten, -1f..1f, "clarity_brighten") { app.setEq(eq.copy(claritySettings = s.copy(brighten = (it * 100).roundToInt() / 100f))) }
    ToneRow("Gain", "%+.1f dB".format(s.boostDb), s.boostDb, -ClaritySettings.MAX_BOOST_DB..ClaritySettings.MAX_BOOST_DB, "clarity_boost") { v ->
        app.setEq(eq.copy(claritySettings = s.copy(boostDb = (v * 2).roundToInt() / 2f)))
    }
}

private fun lean(v: Float, even: String, below: String, above: String): String {
    val pct = (abs(v) * 100).roundToInt()
    return when {
        pct == 0 -> even
        v < 0 -> "$below $pct%"
        else -> "$above $pct%"
    }
}

/** What even volume is doing now, in dB. */
@Composable
private fun LevelingNow(app: DesktopApp) {
    val c = LocalHarmonyColors.current
    var db by remember { mutableFloatStateOf(app.engine.levelingDb) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) withFrameMillis { now -> if (now - last >= 400) { last = now; db = app.engine.levelingDb } }
    }
    Mono("Now %+.1f dB".format(db), c.accent, Modifier.padding(start = 16.dp))
}

/** Hold to hear the music without any of the sound shaping; let go to hear it with. */
@Composable
private fun HoldToCompare(app: DesktopApp, enabled: Boolean) {
    val c = LocalHarmonyColors.current
    var held by remember { mutableStateOf(false) }
    Box(
        Modifier
            .height(44.dp)
            .clip(RoundedCornerShape(50))
            .background(if (held) c.accent else c.primary.copy(alpha = if (enabled) 1f else 0.5f))
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .pointerInput(enabled) {
                detectTapGestures(onPress = {
                    if (!enabled) return@detectTapGestures
                    held = true
                    app.engine.bypass = true
                    try {
                        tryAwaitRelease()
                    } finally {
                        held = false
                        app.engine.bypass = false
                    }
                })
            }
            .padding(horizontal = 24.dp)
            .testTag("eq_compare"),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (held) "Without the equalizer" else "Hold to compare", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = c.onPrimary)
    }
}
