package com.harmony.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.OUTPUT_RATES
import com.harmony.desktop.engine.EqConfig
import com.harmony.desktop.engine.Parametric
import com.harmony.desktop.engine.PeqBand
import com.harmony.desktop.engine.PeqType
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

private fun f1(v: Float) = String.format(Locale.ROOT, "%.1f", v)
private fun db(v: Float) = (if (v > 0) "+" else if (v < 0) "−" else "") + f1(abs(v)) + " dB"
private fun hz(v: Float) = if (v >= 1000) f1(v / 1000f).removeSuffix(".0") + " kHz" else "${v.toInt()} Hz"

/** "‹ Settings · Sound and devices": the way back from a settings page. */
@Composable
fun Crumb(back: String, here: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalHarmonyColors.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.press(onBack, label = back, tag = "crumb_back"), verticalAlignment = Alignment.CenterVertically) {
            Icon(RichIcons.Left, null, tint = c.accent, modifier = Modifier.size(14.dp))
            Body(back, Modifier.padding(start = 4.dp), size = 13.sp, weight = FontWeight.Medium, color = c.accent)
        }
        Body(" · $here", size = 13.sp)
    }
}

/** A number typed in a small box; Enter or leaving keeps it. */
@Composable
fun NumField(value: String, onDone: (String) -> Unit, width: Dp = 64.dp, suffix: String? = null, selected: Boolean = false, tag: String? = null) {
    val c = LocalHarmonyColors.current
    var commit by remember { mutableIntStateOf(0) }
    var text by remember(value, commit) { mutableStateOf(value) }
    val latestOnDone by rememberUpdatedState(onDone)
    fun finish() {
        latestOnDone(text)
        commit++
    }
    Row(
        Modifier.width(width).height(28.dp).clip(RoundedCornerShape(6.dp)).background(c.surface).border(if (selected) 1.5.dp else 1.dp, if (selected) c.ink else c.line, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            text, { text = it }, singleLine = true,
            textStyle = TextStyle(fontFamily = PlexMono, fontSize = 12.sp, color = c.ink, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(c.accent),
            modifier = Modifier.weight(1f).onPreviewKeyEvent { if (it.key == Key.Enter && it.type == KeyEventType.KeyDown) { finish(); true } else false }
                .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                .onFocusLost { if (text != value) finish() },
        )
        if (suffix != null) MonoText(suffix, Modifier.padding(start = 3.dp), size = 10.sp)
    }
}

/** Runs [block] when the field loses the focus it had. */
@Composable
private fun Modifier.onFocusLost(block: () -> Unit): Modifier {
    var had by remember { mutableStateOf(false) }
    return this.onFocusChanged { s -> if (had && !s.isFocused) block(); had = s.isFocused }
}

/** A Sound studio module: an icon, a title and line, the switch, and its controls. */
@Composable
private fun Module(icon: ImageVector, title: String, detail: String, on: Boolean, onToggle: (Boolean) -> Unit, enabled: Boolean = true, tag: String? = null, content: @Composable ColumnScope.() -> Unit = {}) {
    val c = LocalHarmonyColors.current
    RCard(Modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier)) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(7.dp)).background(if (on) c.selected else c.soft), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = if (on) c.accent else c.muted, modifier = Modifier.size(15.dp))
                }
                Column(Modifier.padding(start = 14.dp).weight(1f)) {
                    Body(title, size = 14.sp, weight = FontWeight.SemiBold, color = if (enabled) c.ink else c.muted)
                    Body(detail, size = 12.sp, maxLines = 2)
                }
                RToggle(on, onToggle, enabled = enabled, tag = tag?.let { "${it}_toggle" })
            }
            if (on) Column(Modifier.padding(start = 44.dp, top = 12.dp), content = content)
        }
    }
}

/** The saved presets of the person's own: "name" → bands, kept in the user file. */
private fun customPresets(app: DesktopApp): Map<String, Pair<List<PeqBand>, Float>> =
    app.user.current.prefs.filterKeys { it.startsWith("preset:") }.mapNotNull { (k, v) ->
        decodePreset(v)?.let { k.removePrefix("preset:") to it }
    }.toMap()

private fun encodePreset(bands: List<PeqBand>, pre: Float) = (listOf(pre.toString()) + bands.map { "${it.type.name},${it.freqHz},${it.gainDb},${it.q},${it.on}" }).joinToString("|")

/**
 * Sound studio (Figma "Sound studio"): presets, then each stage of the sound
 * as a module with its switch: headroom, parametric EQ, tone, graphic EQ,
 * Clarity, crossfeed, width and leveling; what you hear and A/B on the right.
 */
@Composable
fun SoundStudioPage(app: DesktopApp) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val settings by app.settingsFlow.collectAsState()
    val user by app.user.data.collectAsState()
    val np by app.deck.nowPlaying.collectAsState()
    val eq = settings.eq
    val track = app.currentTrack(np)
    val presets = SoundPresets.all + customPresets(app)
    val chosen = user.pref("peqPreset", "Flat")
    val saved = presets[chosen]
    val changed = saved != null && (saved.first != eq.peq || saved.second != eq.peqPreampDb)
    var saving by remember { mutableStateOf(false) }
    RichPage(tag = "sound_studio") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 34.dp, bottom = 44.dp)) {
            RichTitle("Sound studio", eyebrow = "Settings · Sound") {
                Row(
                    Modifier.height(40.dp).clip(RoundedCornerShape(8.dp)).background(c.surface).border(1.dp, c.line, RoundedCornerShape(8.dp)).press({ nav.go(Place.DeviceSetup) }, label = "Device setup").padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(RichIcons.Monitor, null, tint = c.ink, modifier = Modifier.size(15.dp))
                    Column(Modifier.padding(start = 8.dp)) {
                        Body("This computer", size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                        Body(shortOutput(settings.outputDevice), size = 11.sp)
                    }
                    Icon(RichIcons.Right, null, tint = c.muted, modifier = Modifier.padding(start = 10.dp).size(13.dp))
                }
                Row(
                    Modifier.height(40.dp).clip(RoundedCornerShape(8.dp)).background(c.selected).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Body("Sound studio on", Modifier.padding(end = 10.dp), size = 13.sp, weight = FontWeight.SemiBold, color = c.accent)
                    RToggle(eq.enabled, { app.setEq(eq.copy(enabled = it)) }, tag = "studio_on")
                }
            }
            // Presets.
            Row(Modifier.padding(top = 18.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MonoText("PRESET", Modifier.padding(end = 6.dp), size = 9.sp)
                presets.keys.forEach { name -> RChip(name, name == chosen, { if (name in SoundPresets.all) SoundPresets.apply(app, name) else presets[name]?.let { (b, p) -> app.setEq(eq.copy(enabled = true, peq = b, peqOn = b.isNotEmpty(), peqPreampDb = p)); app.user.setPref("peqPreset", name) } }, icon = if (name == chosen) RichIcons.Check else null, tag = "preset_$name") }
                Box {
                    Row(
                        Modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).border(1.dp, c.accent.copy(alpha = 0.5f), RoundedCornerShape(15.dp)).press({ saving = true }, label = "Save as preset", tag = "preset_save").padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(RichIcons.Plus, null, tint = c.accent, modifier = Modifier.size(13.dp))
                        Body("Save as preset", Modifier.padding(start = 5.dp), size = 12.sp, weight = FontWeight.Medium, color = c.accent)
                    }
                    if (saving) RMenu({ saving = false }) {
                        RMenuField("Name the preset") { n ->
                            val name = n.trim()
                            if (name.isNotBlank() && name !in SoundPresets.all) { app.user.setPref("preset:$name", encodePreset(eq.peq, eq.peqPreampDb)); app.user.setPref("peqPreset", name) }
                            saving = false
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (changed) Body("Unsaved changes", size = 12.sp, color = c.low)
            }
            Row(Modifier.padding(top = 18.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val peak = Parametric.peakDb(if (eq.peqOn) eq.peq else emptyList()) + (if (eq.peqOn) eq.peqPreampDb else 0f) + eq.headroomDb
                    Module(RichIcons.Gauge, "Headroom management", "Lowers the level before processing so EQ boosts never clip", eq.headroomDb < 0f, { app.setEq(eq.copy(enabled = true, headroomDb = if (it) -3f else 0f)) }, tag = "mod_headroom") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MonoText(db(eq.headroomDb), Modifier.width(64.dp), size = 12.sp, color = c.ink)
                            Slider01((eq.headroomDb + 12f) / 12f, { app.setEq(eq.copy(headroomDb = (it * 12f - 12f).coerceIn(-12f, 0f).let { v -> kotlin.math.round(v * 2) / 2 })) }, Modifier.weight(1f))
                            Spacer(Modifier.width(14.dp))
                            ClipBadge(peak)
                        }
                    }
                    Module(RichIcons.Eq, "Parametric EQ", "${eq.peq.size} bands · preamp ${db(eq.peqPreampDb)}", eq.peqOn, { app.setEq(eq.copy(enabled = true, peqOn = it)) }, tag = "mod_peq") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MiniCurve(eq.peq, Modifier.weight(1f).height(64.dp))
                            Column(Modifier.padding(start = 18.dp).width(200.dp)) {
                                RButton("Edit bands", { nav.go(Place.Peq) }, icon = RichIcons.Edit, height = 34.dp, tag = "peq_edit")
                                eq.peq.filter { it.on && it.gainDb != 0f }.sortedByDescending { abs(it.gainDb) }.take(2).forEach { b ->
                                    Body("${if (b.gainDb > 0) "Boost" else "Cut"} ${db(b.gainDb).replace(" dB", "")} at ${hz(b.freqHz)} · ${b.type.label.lowercase()}", Modifier.padding(top = 6.dp), size = 11.sp)
                                }
                            }
                        }
                    }
                    Module(RichIcons.Sparkles, "Tone", "Simple bass and treble tilt", eq.bassDb != 0f || eq.trebleDb != 0f, { app.setEq(eq.copy(enabled = true, bassDb = if (it) 2f else 0f, trebleDb = if (it) 1f else 0f)) }, tag = "mod_tone") {
                        LabeledSlider("Bass", eq.bassDb, -12f, 12f) { app.setEq(eq.copy(bassDb = it)) }
                        LabeledSlider("Treble", eq.trebleDb, -12f, 12f) { app.setEq(eq.copy(trebleDb = it)) }
                    }
                    Module(RichIcons.Wave, "Graphic EQ", "Ten bands, the classic way", eq.winampGainsDb.any { it != 0f } || user.flag("graphicOpen", false), { on ->
                        app.user.setPref("graphicOpen", on)
                        if (!on) app.setEq(eq.copy(winampGainsDb = List(10) { 0f }, winampPreampDb = 0f)) else app.setEq(eq.copy(enabled = true))
                    }, tag = "mod_graphic") { Bands(app, eq, Modifier.fillMaxWidth().height(190.dp)) }
                    Module(RichIcons.Feather, "Clarity", if (eq.studio.classic) "Classic · saved sound" else "Adaptive equalization · " + eq.studio.mode.name, eq.clarity, { app.setEq(eq.copy(enabled = true, clarity = it)) }, tag = "mod_clarity") { ClarityEditor(app, eq) }
                    Module(RichIcons.Headphones, "Crossfeed", "Blends left and right for easier headphone listening", eq.crossfeed > 0, { app.setEq(eq.copy(enabled = true, crossfeed = if (it) 2 else 0)) }, tag = "mod_crossfeed") {
                        RSegmented(listOf("Light", "Medium", "Strong"), (eq.crossfeed - 1).coerceIn(0, 2), { app.setEq(eq.copy(crossfeed = it + 1)) }, tag = "crossfeed_level")
                    }
                    Module(RichIcons.Speaker, "Stereo width", "Narrower towards mono, or wider than recorded", eq.width != 1f, { app.setEq(eq.copy(enabled = true, width = if (it) 1.3f else 1f)) }, tag = "mod_width") {
                        LabeledSlider("Width", eq.width * 100f, 0f, 200f, unit = "%") { app.setEq(eq.copy(width = it / 100f)) }
                    }
                    Module(RichIcons.Volume, "Volume leveling", "Songs come out at a similar loudness", eq.leveling, { app.setEq(eq.copy(leveling = it)) }, tag = "mod_leveling")
                    Module(RichIcons.Speaker, "Speaker setup", "Delay and level for each speaker · not available yet", false, {}, enabled = false)
                    Module(RichIcons.File, "Room correction", "Convolution filters made for your room · not available yet", false, {}, enabled = false)
                }
                // What you hear, and A/B.
                Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    val q = signalQuality(track, np, eq, app.engine)
                    RCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Heading("What you hear", 16.sp, Modifier.weight(1f))
                                Row(Modifier.height(22.dp).clip(RoundedCornerShape(11.dp)).background(q.soft(c)).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(q.color(c)))
                                    Body(q.label, Modifier.padding(start = 5.dp), size = 11.sp, weight = FontWeight.Medium, color = q.color(c))
                                }
                            }
                            val lines = buildList {
                                add((if (np == null) "Nothing playing" else formatLong(track, np).removeSuffix(" · stereo")) to SignalQuality.LOSSLESS)
                                val src = sourceRate(track, np)
                                if (src != null && src != app.engine.sampleRate) add("→ ${sampleRateLabel(app.engine.sampleRate)}" to SignalQuality.HIGH)
                                if (eq.enabled && eq.shapes()) add("EQ · headroom ${db(eq.headroomDb)}" to SignalQuality.ENHANCED)
                                add("Windows shared mode · ${outputLabel(app.engine)}" to if (q == SignalQuality.LOSSLESS) SignalQuality.LOSSLESS else SignalQuality.HIGH)
                            }
                            lines.forEach { (l, s) ->
                                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(7.dp).clip(CircleShape).background(s.color(c)))
                                    Body(l, Modifier.padding(start = 10.dp), size = 13.sp, color = c.ink)
                                }
                            }
                        }
                    }
                    RCard(Modifier.fillMaxWidth(), fill = c.selected, stroke = c.selected) {
                        Column(Modifier.padding(18.dp)) {
                            Heading("Compare", 16.sp)
                            Body("Switch between this preset and the untouched file while the song plays.", Modifier.padding(top = 4.dp), size = 12.sp, color = c.ink, maxLines = 3)
                            RSegmented(listOf("Original", chosen), if (eq.enabled) 1 else 0, { app.setEq(eq.copy(enabled = it == 1)) }, Modifier.padding(top = 12.dp), tag = "studio_compare")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipBadge(peakDb: Float) {
    val c = LocalHarmonyColors.current
    val safe = peakDb <= 0.05f
    Row(Modifier.height(22.dp).clip(RoundedCornerShape(11.dp)).background((if (safe) c.lossless else c.clip).copy(alpha = 0.12f)).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(if (safe) c.lossless else c.clip))
        Body(if (safe) "No clipping" else "May clip by ${f1(peakDb)} dB", Modifier.padding(start = 5.dp), size = 11.sp, weight = FontWeight.Medium, color = if (safe) c.lossless else c.clip)
    }
}

/** A thin slider from 0 to 1. */
@Composable
fun Slider01(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier, tag: String? = null) {
    val c = LocalHarmonyColors.current
    val change by rememberUpdatedState(onChange)
    BoxWithConstraints(
        modifier.height(20.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .pointerInput(Unit) { detectTapGestures { if (size.width > 0) change((it.x / size.width).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) { detectDragGestures { ch, _ -> if (size.width > 0) change((ch.position.x / size.width).coerceIn(0f, 1f)) } },
        contentAlignment = Alignment.CenterStart,
    ) {
        val v = if (value.isFinite()) value.coerceIn(0f, 1f) else 0f
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.waveRest))
        Box(Modifier.fillMaxWidth(v).height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.accentFill))
        Box(Modifier.offset(x = maxWidth * v - 7.dp).size(14.dp).clip(CircleShape).background(c.surface).border(2.dp, c.accentFill, CircleShape))
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, min: Float, max: Float, unit: String = "dB", onChange: (Float) -> Unit) {
    val c = LocalHarmonyColors.current
    Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Body(label, Modifier.width(60.dp), size = 12.sp, color = c.ink)
        Slider01((value - min) / (max - min), { onChange(kotlin.math.round((min + it * (max - min)) * 2) / 2) }, Modifier.weight(1f))
        MonoText(if (unit == "dB") db(value) else "${value.toInt()} $unit", Modifier.padding(start = 12.dp).width(64.dp), size = 11.sp, color = c.ink)
    }
}

private fun xOf(f: Double, w: Float): Float {
    val safeF = if (f.isFinite()) f.coerceIn(20.0, 20_000.0) else 1_000.0
    return ((log10(safeF) - log10(20.0)) / (log10(20_000.0) - log10(20.0)) * w).toFloat()
}

private fun fOf(x: Float, w: Float): Double {
    if (w <= 0f || !x.isFinite()) return 20.0
    return 10.0.pow(log10(20.0) + (x / w).coerceIn(0f, 1f).toDouble() * (log10(20_000.0) - log10(20.0)))
}

@Composable
private fun MiniCurve(bands: List<PeqBand>, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    Canvas(modifier) {
        val mid = size.height / 2
        drawLine(c.line, Offset(0f, mid), Offset(size.width, mid))
        val path = Path()
        var x = 0f
        while (x <= size.width) {
            val y = mid - Parametric.responseDb(bands, fOf(x, size.width)) / 12f * mid
            if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
            x += 3f
        }
        drawPath(path, c.accentFill, style = Stroke(2.dp.toPx()))
    }
}

/** The colours of the bands, in order. */
private fun bandTone(i: Int, c: HarmonyColors) = tagTone(listOf(0, 4, 7, 3, 2, 5, 1, 6)[i % 8], c)

/**
 * The parametric equalizer (Figma "Parametric EQ"): the curve with a point per
 * band to drag (scroll for width, double-click to add), the band table, the
 * preamp, A/B between two settings, and Equalizer APO import and export.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun PeqPage(app: DesktopApp) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val fx = LocalPlayerFx.current
    val settings by app.settingsFlow.collectAsState()
    val user by app.user.data.collectAsState()
    val eq = settings.eq
    val bands = eq.peq
    var sel by remember { mutableIntStateOf(-1) }
    val auto = user.flag("peqAutoPreamp", true)
    fun put(b: List<PeqBand>, preamp: Float? = null) {
        val pre = preamp ?: if (auto) -Parametric.peakDb(b).coerceAtLeast(0f).let { kotlin.math.ceil(it * 2) / 2 } else eq.peqPreampDb
        app.setEq(eq.copy(enabled = true, peqOn = true, peq = b, peqPreampDb = pre))
    }
    val slotB = user.pref("peqSlotB", "")
    val inB = user.flag("peqInB", false)
    RichPage(tag = "peq_page") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 26.dp, bottom = 44.dp)) {
            Crumb("Sound studio", "${user.pref("peqPreset", "Custom")} preset", { nav.back() })
            Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Heading("Parametric EQ", 36.sp)
                RToggle(eq.peqOn, { app.setEq(eq.copy(enabled = true, peqOn = it)) }, Modifier.padding(start = 14.dp), tag = "peq_on")
                Spacer(Modifier.weight(1f))
                RSegmented(listOf("A · ${user.pref("peqPreset", "Current")}", "B · " + if (slotB.isBlank()) "Flat" else "Saved"), if (inB) 1 else 0, { i ->
                    if ((i == 1) == inB) return@RSegmented
                    // Swap the playing setting with the other slot.
                    val other = slotB.takeIf { it.isNotBlank() }?.let { decodePreset(it) } ?: (emptyList<PeqBand>() to 0f)
                    app.user.setPref("peqSlotB", encodePreset(bands, eq.peqPreampDb))
                    app.user.setPref("peqInB", i == 1)
                    put(other.first, other.second)
                }, tag = "peq_ab")
                Spacer(Modifier.width(10.dp))
                RButton("Import", { importApo(app, eq, fx) }, icon = RichIcons.File, kind = RKind.Outline, height = 36.dp, tag = "peq_import")
                Spacer(Modifier.width(8.dp))
                RButton("Export", { exportApo(eq, fx) }, icon = RichIcons.Download, kind = RKind.Outline, height = 36.dp, enabled = bands.isNotEmpty(), tag = "peq_export")
                Spacer(Modifier.width(8.dp))
                RButton("Reset", { put(emptyList(), 0f); sel = -1 }, icon = RichIcons.X, kind = RKind.Outline, height = 36.dp, tag = "peq_reset")
            }
            // The graph.
            RCard(Modifier.padding(top = 18.dp).fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    PeqGraph(bands, sel, { sel = it }, { put(it) }, Modifier.fillMaxWidth().height(300.dp))
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Body("Drag a point to change frequency and gain. Scroll on a point to change its width. Double-click empty space to add a band.", Modifier.weight(1f), size = 12.sp)
                        val peak = Parametric.peakDb(bands) + eq.peqPreampDb
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (peak <= 0.05f) c.lossless else c.clip))
                        Body("Peak after preamp ${db(peak)} · ${if (peak <= 0.05f) "safe" else "may clip"}", Modifier.padding(start = 6.dp), size = 12.sp, color = if (peak <= 0.05f) c.lossless else c.clip)
                    }
                }
            }
            // The band table needs about 600 wide: in a narrow window the Preamp card goes under it.
            BoxWithConstraints(Modifier.padding(top = 18.dp).fillMaxWidth()) {
                val bandTable: @Composable (Modifier) -> Unit = { m ->
                    RCard(m) {
                        Column(Modifier.padding(vertical = 12.dp)) {
                            Row(Modifier.padding(horizontal = 16.dp).height(26.dp), verticalAlignment = Alignment.CenterVertically) {
                                listOf("BAND" to 50, "ON" to 56, "TYPE" to 130, "FREQUENCY" to 110, "GAIN" to 110, "Q" to 80).forEach { (h, w) -> MonoText(h, Modifier.width(w.dp), size = 9.sp) }
                            }
                            bands.forEachIndexed { i, b ->
                                Row(
                                    Modifier.fillMaxWidth().height(40.dp).background(if (i == sel) c.selected.copy(alpha = 0.6f) else Color.Transparent).press({ sel = i }, label = "Band ${i + 1}").padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.width(50.dp)) { Box(Modifier.size(20.dp).clip(CircleShape).background(bandTone(i, c)), contentAlignment = Alignment.Center) { MonoText("${i + 1}", size = 10.sp, color = Color.White) } }
                                    Box(Modifier.width(56.dp)) { RToggle(b.on, { on -> put(bands.mapIndexed { j, x -> if (j == i) x.copy(on = on) else x }) }, tag = "band_on_$i") }
                                    Box(Modifier.width(130.dp)) { RSelect(b.type.label, PeqType.entries.map { it.label }, { l -> put(bands.mapIndexed { j, x -> if (j == i) x.copy(type = PeqType.entries.first { it.label == l }) else x }) }) }
                                    Box(Modifier.width(110.dp)) { NumField(hz(b.freqHz).substringBefore(' '), { s -> parseHz(s, b.freqHz)?.let { f -> put(bands.mapIndexed { j, x -> if (j == i) x.copy(freqHz = f) else x }) } }, 86.dp, if (b.freqHz >= 1000) "kHz" else "Hz", i == sel, tag = "band_freq_$i") }
                                    Box(Modifier.width(110.dp)) { NumField(f1(b.gainDb), { s -> s.replace('−', '-').replace("+", "").toFloatOrNull()?.let { g -> put(bands.mapIndexed { j, x -> if (j == i) x.copy(gainDb = g.coerceIn(-18f, 18f)) else x }) } }, 86.dp, "dB", i == sel, tag = "band_gain_$i") }
                                    Box(Modifier.width(80.dp)) { NumField(f1(b.q), { s -> s.toFloatOrNull()?.let { q -> put(bands.mapIndexed { j, x -> if (j == i) x.copy(q = q.coerceIn(0.1f, 10f)) else x }) } }, 52.dp, selected = i == sel, tag = "band_q_$i") }
                                    Spacer(Modifier.weight(1f))
                                    SmallRound(RichIcons.X, "Remove band ${i + 1}", { put(bands.filterIndexed { j, _ -> j != i }); sel = -1 }, 26.dp, tag = "band_remove_$i")
                                }
                            }
                            Row(Modifier.padding(start = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.press({ if (bands.size < 10) { put(bands + PeqBand(PeqType.PEAK, 1_000f, 0f, 1f)); sel = bands.size } }, enabled = bands.size < 10, label = "Add band", tag = "band_add"), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(RichIcons.Plus, null, tint = c.accent, modifier = Modifier.size(14.dp))
                                    Body("Add band", Modifier.padding(start = 6.dp), size = 13.sp, weight = FontWeight.SemiBold, color = c.accent)
                                }
                                MonoText("${bands.size} OF 10", Modifier.padding(start = 12.dp), size = 9.sp)
                            }
                        }
                    }
                }
                val preampCard: @Composable (Modifier) -> Unit = { m ->
                    RCard(m) {
                        Column(Modifier.padding(18.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Heading("Preamp", 17.sp, Modifier.weight(1f))
                                Heading(db(eq.peqPreampDb), 20.sp)
                            }
                            Slider01((eq.peqPreampDb + 12f) / 12f, { app.user.setPref("peqAutoPreamp", false); app.setEq(eq.copy(peqPreampDb = kotlin.math.round((it * 12f - 12f) * 2) / 2)) }, Modifier.padding(top = 12.dp).fillMaxWidth(), tag = "peq_preamp")
                            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Body("Set preamp automatically", Modifier.weight(1f), size = 13.sp, color = c.ink)
                                RToggle(auto, { on -> app.user.setPref("peqAutoPreamp", on); if (on) app.setEq(eq.copy(peqPreampDb = -Parametric.peakDb(bands).coerceAtLeast(0f).let { kotlin.math.ceil(it * 2) / 2 })) }, tag = "peq_auto")
                            }
                            Body("Harmony lowers the preamp by your largest boost so the EQ can never clip.", Modifier.padding(top = 6.dp), size = 12.sp, maxLines = 3)
                        }
                    }
                }
                if (maxWidth < 920.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        bandTable(Modifier.fillMaxWidth())
                        preampCard(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        bandTable(Modifier.weight(1f))
                        preampCard(Modifier.width(300.dp))
                    }
                }
            }
        }
    }
}

private fun decodePreset(v: String): Pair<List<PeqBand>, Float>? = runCatching {
    val parts = v.split('|')
    val pre = parts[0].toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-12f, 0f) ?: return null
    val bands = parts.drop(1).filter { it.isNotBlank() }.mapNotNull { b ->
        val x = b.split(',')
        if (x.size < 5) return@mapNotNull null
        val type = runCatching { PeqType.valueOf(x[0]) }.getOrNull() ?: return@mapNotNull null
        val freq = x[1].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }?.coerceIn(20f, 20_000f) ?: return@mapNotNull null
        val gain = x[2].toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-18f, 18f) ?: return@mapNotNull null
        val q = x[3].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.1f, 10f) ?: 0.71f
        PeqBand(type, freq, gain, q, x[4].toBoolean())
    }
    bands to pre
}.getOrNull()

private fun parseHz(s: String, old: Float): Float? {
    val t = s.trim().lowercase().replace(",", ".")
    val k = t.endsWith("k") || t.endsWith("khz") || (old >= 1000 && !t.endsWith("hz"))
    val n = t.removeSuffix("khz").removeSuffix("hz").removeSuffix("k").trim().toFloatOrNull() ?: return null
    return (if (k) n * 1000f else n).coerceIn(20f, 20_000f)
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun PeqGraph(bands: List<PeqBand>, sel: Int, onSelect: (Int) -> Unit, onChange: (List<PeqBand>) -> Unit, modifier: Modifier) {
    val c = LocalHarmonyColors.current
    val density = LocalDensity.current
    var hover by remember { mutableIntStateOf(-1) }
    var dragging by remember { mutableIntStateOf(-1) }
    val latest = rememberUpdatedState(bands)
    val latestOnSelect = rememberUpdatedState(onSelect)
    val latestOnChange = rememberUpdatedState(onChange)
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val left = with(density) { 36.dp.toPx() }
        val vPad = with(density) { 14.dp.toPx() }
        val hitRadius = with(density) { 22.dp.toPx() }
        val gw = (w - left).coerceAtLeast(1f)
        val halfH = (h / 2f - vPad).coerceAtLeast(1f)
        fun yOf(db: Float) = h / 2f - db / 12f * halfH
        fun dbOf(y: Float) = ((h / 2f - y) / halfH * 12f).coerceIn(-12f, 12f)
        fun pointOf(b: PeqBand) = Offset(left + xOf(b.freqHz.toDouble(), gw), yOf(b.gainDb.coerceIn(-18f, 18f)))
        fun hit(p: Offset) = latest.value.indices.minByOrNull { (pointOf(latest.value[it]) - p).getDistance() }?.takeIf { (pointOf(latest.value[it]) - p).getDistance() < hitRadius } ?: -1
        Canvas(
            Modifier.fillMaxSize().testTag("peq_graph")
                .onPointerEvent(PointerEventType.Move) { hover = hit(it.changes.first().position) }
                .onPointerEvent(PointerEventType.Exit) { hover = -1 }
                .onPointerEvent(PointerEventType.Scroll) { e ->
                    val i = hit(e.changes.first().position).takeIf { it >= 0 } ?: return@onPointerEvent
                    val d = e.changes.first().scrollDelta.y
                    latestOnChange.value(latest.value.mapIndexed { j, b -> if (j == i) b.copy(q = (b.q * if (d > 0) 0.9f else 1.1f).coerceIn(0.1f, 10f)) else b })
                }
                .pointerInput(w, h, density) {
                    detectTapGestures(
                        onTap = { p -> latestOnSelect.value(hit(p)) },
                        onDoubleTap = { p ->
                            if (hit(p) < 0 && latest.value.size < 10) {
                                val f = fOf(p.x - left, gw).toFloat().coerceIn(20f, 20_000f)
                                latestOnChange.value(latest.value + PeqBand(PeqType.PEAK, f, kotlin.math.round(dbOf(p.y) * 2) / 2, 1f))
                                latestOnSelect.value(latest.value.size)
                            }
                        },
                    )
                }
                .pointerInput(w, h, density) {
                    detectDragGestures(
                        onDragStart = { p -> dragging = hit(p); if (dragging >= 0) latestOnSelect.value(dragging) },
                        onDragEnd = { dragging = -1 }, onDragCancel = { dragging = -1 },
                    ) { ch, _ ->
                        val i = dragging
                        if (i >= 0) {
                            val p = ch.position
                            val f = fOf((p.x - left).coerceIn(0f, gw), gw).toFloat().coerceIn(20f, 20_000f)
                            latestOnChange.value(latest.value.mapIndexed { j, b -> if (j == i) b.copy(freqHz = (kotlin.math.round(f / 1f) * 1f), gainDb = kotlin.math.round(dbOf(p.y) * 10) / 10) else b })
                        }
                    }
                },
        ) {
            // The grid.
            val hDash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            val vDash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 5.dp.toPx()))
            listOf(12, 6, 0, -6, -12).forEach { d -> drawLine(if (d == 0) c.ink.copy(alpha = 0.25f) else c.line, Offset(left, yOf(d.toFloat())), Offset(w, yOf(d.toFloat())), pathEffect = if (d == 0) null else hDash) }
            listOf(20, 50, 100, 200, 500, 1000, 2000, 5000, 10_000, 20_000).forEach { f -> drawLine(c.line, Offset(left + xOf(f.toDouble(), gw), 0f), Offset(left + xOf(f.toDouble(), gw), h), pathEffect = vDash) }
            // The selected band's width.
            if (sel in bands.indices) {
                val b = bands[sel]
                val safeQ = b.q.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.1f, 10f) ?: 0.71f
                val safeFreq = b.freqHz.takeIf { it.isFinite() }?.coerceIn(20f, 20_000f) ?: 1_000f
                val bw = (safeFreq / (2f * safeQ)).coerceAtLeast(5f)
                val x0 = left + xOf((safeFreq - bw).coerceAtLeast(20f).toDouble(), gw)
                val x1 = left + xOf((safeFreq + bw).coerceAtMost(20_000f).toDouble(), gw)
                drawRect(bandTone(sel, c).copy(alpha = 0.1f), Offset(x0, 0f), androidx.compose.ui.geometry.Size(x1 - x0, h))
            }
            // The curve and its fill.
            val path = Path()
            val fill = Path()
            val step = 3.dp.toPx().coerceAtLeast(1f)
            var x = 0f
            while (x <= gw) {
                val y = yOf(Parametric.responseDb(bands, fOf(x, gw)))
                if (x == 0f) { path.moveTo(left + x, y); fill.moveTo(left + x, yOf(0f)); fill.lineTo(left + x, y) } else { path.lineTo(left + x, y); fill.lineTo(left + x, y) }
                x += step
            }
            fill.lineTo(w, yOf(0f)); fill.close()
            drawPath(fill, c.accentFill.copy(alpha = 0.1f))
            drawPath(path, c.accentFill, style = Stroke(2.5.dp.toPx()))
            bands.forEachIndexed { i, b ->
                val p = pointOf(b)
                val r = (if (i == sel || i == hover) 12.dp else 10.dp).toPx()
                drawCircle(Color.White, r + 2.dp.toPx(), p)
                drawCircle(bandTone(i, c).copy(alpha = if (b.on) 1f else 0.4f), r, p)
            }
        }
        // Labels.
        listOf(12, 6, 0, -6, -12).forEach { d ->
            MonoText((if (d > 0) "+$d" else "$d"), Modifier.offset(y = with(density) { yOf(d.toFloat()).toDp() - 7.dp }), size = 9.sp)
        }
        bands.forEachIndexed { i, b ->
            val p = pointOf(b)
            with(density) {
                Box(Modifier.offset(x = p.x.toDp() - 12.dp, y = p.y.toDp() - 12.dp).size(24.dp), contentAlignment = Alignment.Center) {
                    MonoText("${i + 1}", size = 10.sp, color = Color.White)
                }
            }
        }
        val tip = if (hover >= 0) hover else if (dragging >= 0) dragging else -1
        if (tip in bands.indices) {
            val b = bands[tip]
            val p = pointOf(b)
            with(density) {
                val maxTipX = (w.toDp() - 220.dp).coerceAtLeast(0.dp)
                val maxTipY = (h.toDp() - 56.dp).coerceAtLeast(0.dp)
                Column(Modifier.offset(x = (p.x.toDp() - 20.dp).coerceIn(0.dp, maxTipX), y = (p.y.toDp() + 18.dp).coerceIn(0.dp, maxTipY)).clip(RoundedCornerShape(6.dp)).background(c.inkFill).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Body("Band ${tip + 1} · ${b.type.label}", size = 12.sp, weight = FontWeight.SemiBold, color = c.onInkFill)
                    MonoText("${hz(b.freqHz)} · ${db(b.gainDb)} · Q ${f1(b.q)}", size = 10.sp, color = c.onInkFill.copy(alpha = 0.8f))
                }
            }
        }
    }
}

/** Reads an Equalizer APO / AutoEQ file: "Preamp: -6 dB" and "Filter 1: ON PK Fc 105 Hz Gain 2.4 dB Q 0.70". */
private fun importApo(app: DesktopApp, eq: EqConfig, fx: PlayerFx) {
    val d = java.awt.FileDialog(null as java.awt.Frame?, "Import EQ", java.awt.FileDialog.LOAD).apply { isVisible = true }
    val f = d.file?.let { java.io.File(d.directory, it) } ?: return
    val text = runCatching { f.readText() }.getOrNull() ?: return fx.toast("Couldn't read ${f.name}", RichIcons.X)
    var pre = 0f
    val bands = mutableListOf<PeqBand>()
    val num = """(-?\d+(?:\.\d+)?)"""
    val preampRe = Regex("""Preamp:\s*$num""", RegexOption.IGNORE_CASE)
    val filterRe = Regex("""Filter\s*\d*:\s*(ON|OFF)\s+(PK|PEQ|LS|LSC|HS|HSC)\s+Fc\s+$num\s*Hz\s+Gain\s+$num\s*dB(?:\s+Q\s+$num)?""", RegexOption.IGNORE_CASE)
    text.lines().forEach { l ->
        preampRe.find(l)?.groupValues?.get(1)?.toFloatOrNull()?.takeIf { it.isFinite() }?.let { pre = it }
        val m = filterRe.find(l) ?: return@forEach
        val freq = m.groupValues[3].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }?.coerceIn(20f, 20_000f) ?: return@forEach
        val gain = m.groupValues[4].toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-18f, 18f) ?: return@forEach
        val q = (m.groupValues[5].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: 0.71f).coerceIn(0.1f, 10f)
        val type = when (m.groupValues[2].uppercase(Locale.ROOT)) { "LS", "LSC" -> PeqType.LOW_SHELF; "HS", "HSC" -> PeqType.HIGH_SHELF; else -> PeqType.PEAK }
        bands += PeqBand(type, freq, gain, q, m.groupValues[1].equals("ON", true))
    }
    if (bands.isEmpty()) return fx.toast("No filters in ${f.name}", RichIcons.X)
    app.setEq(eq.copy(enabled = true, peqOn = true, peq = bands.take(10), peqPreampDb = pre.coerceIn(-12f, 0f)))
    fx.toast("Imported ${bands.size.coerceAtMost(10)} bands from ${f.name}", RichIcons.Eq)
}

private fun exportApo(eq: EqConfig, fx: PlayerFx) {
    val d = java.awt.FileDialog(null as java.awt.Frame?, "Export EQ", java.awt.FileDialog.SAVE).apply { file = "harmony-eq.txt"; isVisible = true }
    val f = d.file?.let { java.io.File(d.directory, it) } ?: return
    val lines = listOf("Preamp: ${f1(eq.peqPreampDb)} dB") + eq.peq.mapIndexed { i, b ->
        val t = when (b.type) { PeqType.LOW_SHELF -> "LSC"; PeqType.HIGH_SHELF -> "HSC"; PeqType.PEAK -> "PK" }
        "Filter ${i + 1}: ${if (b.on) "ON" else "OFF"} $t Fc ${b.freqHz.toInt()} Hz Gain ${f1(b.gainDb)} dB Q ${String.format(Locale.ROOT, "%.2f", b.q)}"
    }
    runCatching { f.writeText(lines.joinToString("\r\n")) }
        .onSuccess { fx.toast("Saved ${f.name}", RichIcons.Download) }.onFailure { fx.toast("Couldn't save the file", RichIcons.X) }
}

/** A short 1 kHz tone through the chosen output, to check it's the right one. */
private fun playTestTone(device: String?) = Thread {
    runCatching {
        val fmt = javax.sound.sampled.AudioFormat(48_000f, 16, 2, true, false)
        val mixer = javax.sound.sampled.AudioSystem.getMixerInfo().firstOrNull { it.name == device }
        val line = if (mixer != null) javax.sound.sampled.AudioSystem.getSourceDataLine(fmt, mixer) else javax.sound.sampled.AudioSystem.getSourceDataLine(fmt)
        line.open(fmt); line.start()
        val n = 48_000 * 8 / 10
        val buf = ByteArray(n * 4)
        for (i in 0 until n) {
            val env = minOf(1.0, i / 2400.0, (n - i) / 2400.0)
            val s = (kotlin.math.sin(2 * Math.PI * 1000 * i / 48_000.0) * 0.18 * env * Short.MAX_VALUE).toInt()
            for (ch in 0..1) { buf[i * 4 + ch * 2] = (s and 0xff).toByte(); buf[i * 4 + ch * 2 + 1] = (s shr 8).toByte() }
        }
        line.write(buf, 0, buf.size); line.drain(); line.close()
    }
}.apply { isDaemon = true; start() }

/**
 * Device setup (Figma "Sound and devices"): the output, what Harmony sends
 * it, the volume limits, transitions, and the other outputs to switch to.
 */
@Composable
fun DeviceSetupPage(app: DesktopApp) {
    val c = LocalHarmonyColors.current
    val nav = LocalNav.current
    val settings by app.settingsFlow.collectAsState()
    val user by app.user.data.collectAsState()
    val outputs = remember { runCatching { app.outputDevices() }.getOrDefault(emptyList()) }
    RichPage(tag = "device_setup") {
        Column(Modifier.padding(horizontal = RichGutter).padding(top = 26.dp, bottom = 44.dp)) {
            Crumb("Settings", "Sound and devices", { nav.section(Section.SETTINGS) })
            RCard(Modifier.padding(top = 14.dp).fillMaxWidth()) {
                Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)).background(c.selected), contentAlignment = Alignment.Center) { Icon(RichIcons.Speaker, null, tint = c.accent, modifier = Modifier.size(24.dp)) }
                    Column(Modifier.padding(start = 16.dp).weight(1f)) {
                        MonoText("OUTPUT · THIS COMPUTER", size = 9.sp, color = c.accent)
                        Heading(shortOutput(settings.outputDevice).let { if (settings.outputDevice == null) "Windows default" else it }, 30.sp)
                        Body((settings.outputDevice ?: "Whatever Windows uses for sound") + " · shared mode", size = 13.sp)
                    }
                    RButton("Play test sound", { playTestTone(settings.outputDevice) }, icon = RichIcons.Play, tag = "device_test")
                }
            }
            Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SetupCard(RichIcons.Wave, "Output") {
                        SetupRow("Exclusive mode", "Harmony plays through Windows' shared mode, so other apps can play too. Exclusive mode isn't available yet.") { RToggle(false, {}, enabled = false) }
                        SetupRow("Volume control", "Harmony's volume, applied in 32-bit before the output.") { RSegmented(listOf("Harmony"), 0, {}) }
                        val playing = app.engine.sampleRate
                        SetupRow(
                            "Sample rate",
                            "Set it to the Default Format in Windows (Sound settings → this device → Advanced), so Windows doesn't convert again. Songs at another rate are converted once." +
                                if (settings.outputRate != playing) " Restart Harmony to use ${sampleRateLabel(settings.outputRate)}." else "",
                        ) {
                            RSegmented(OUTPUT_RATES.map { sampleRateLabel(it).removeSuffix(" kHz") }, OUTPUT_RATES.indexOf(settings.outputRate).coerceAtLeast(0), { app.setOutputRate(OUTPUT_RATES[it]) })
                        }
                        SetupRow("Channels", "Multichannel files are mixed down to stereo.", last = true) { MonoText("Stereo", size = 12.sp, color = c.ink) }
                    }
                    SetupCard(RichIcons.Lock, "Volume limits") {
                        val comfort = user.int("comfortLimit", 100)
                        val safety = user.int("safetyLimit", 100)
                        SetupRow("Comfort limit", "The slider stops here. Push past it on purpose to go higher.") { NumField("$comfort", { s -> s.toIntOrNull()?.let { app.user.setPref("comfortLimit", it.coerceIn(10, safety)) } }, 52.dp, tag = "limit_comfort") }
                        SetupRow("Safety limit", "Never goes above this, even by mistake.") {
                            NumField("$safety", { s ->
                                s.toIntOrNull()?.let { raw ->
                                    val clamped = raw.coerceIn(10, 100)
                                    app.user.setPref("safetyLimit", clamped)
                                    if (comfort > clamped) app.user.setPref("comfortLimit", clamped)
                                    if (user.int("startupLevel", 40) > clamped) app.user.setPref("startupLevel", clamped)
                                    if (settings.volume * 100 > clamped) app.setVolumeLimited(settings.volume)
                                }
                            }, 52.dp, tag = "limit_safety")
                        }
                        SetupRow("Volume at startup", "Start quietly after a restart.", last = true) {
                            val mode = user.pref("startupVolume", "Last used")
                            RSegmented(listOf("Last used", "Set"), if (mode == "Set") 1 else 0, { app.user.setPref("startupVolume", if (it == 1) "Set" else "Last used") }, tag = "startup_mode")
                            if (mode == "Set") { Spacer(Modifier.width(8.dp)); NumField("${user.int("startupLevel", 40)}", { s -> s.toIntOrNull()?.let { app.user.setPref("startupLevel", it.coerceIn(0, safety)) } }, 52.dp) }
                        }
                    }
                    SetupCard(RichIcons.Clock, "Transitions") {
                        SetupRow("Crossfade", "Blend the end of one track into the next.") {
                            val last = user.int("crossfadeLast", 6)
                            if (settings.crossfadeSeconds > 0) { NumField("${settings.crossfadeSeconds}", { s -> s.toIntOrNull()?.let { app.setCrossfade(it.coerceIn(1, 12)); app.user.setPref("crossfadeLast", it.coerceIn(1, 12)) } }, 52.dp, "s"); Spacer(Modifier.width(10.dp)) }
                            RToggle(settings.crossfadeSeconds > 0, { on -> app.setCrossfade(if (on) last else 0) }, tag = "device_crossfade")
                        }
                        SetupRow("Volume leveling", "Songs come out at a similar loudness.", last = true) {
                            val modes = listOf("Off", "Track", "Album", "Auto")
                            RSegmented(modes, if (!settings.eq.leveling) 0 else modes.indexOf(user.pref("levelMode", "Auto")).coerceAtLeast(1), { i ->
                                if (i == 0) app.setEq(settings.eq.copy(leveling = false)) else { app.user.setPref("levelMode", modes[i]); app.setEq(settings.eq.copy(leveling = true)) }
                            }, tag = "device_leveling")
                        }
                    }
                }
                Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    RCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            Heading("What Harmony sends", 16.sp)
                            InfoPair("Sample rate", "48 kHz")
                            InfoPair("Bit depth", "16-bit")
                            InfoPair("Channels", "Stereo")
                            InfoPair("Mode", "Shared")
                            InfoPair("Volume", "${(settings.volume * 100).toInt()} · limit ${user.int("safetyLimit", 100)}")
                        }
                    }
                    RCard(Modifier.fillMaxWidth(), fill = c.selected, stroke = c.selected) {
                        Column(Modifier.padding(18.dp)) {
                            Heading("Check the output", 16.sp)
                            Body("Play a short tone to hear which device Harmony is using.", Modifier.padding(top = 4.dp), size = 12.sp, color = c.ink, maxLines = 3)
                            RButton("Play test sound", { playTestTone(settings.outputDevice) }, Modifier.padding(top = 12.dp), icon = RichIcons.Play, kind = RKind.Primary, height = 34.dp)
                        }
                    }
                    RCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(18.dp)) {
                            Heading("Outputs", 16.sp)
                            (listOf<String?>(null) + outputs).forEach { o ->
                                val on = settings.outputDevice == o
                                HoverRow(Modifier.padding(top = 6.dp).fillMaxWidth().height(44.dp), selected = on, onClick = { app.setOutputDevice(o) }) {
                                    Icon(if (o?.contains("head", true) == true) RichIcons.Headphones else if (o == null) RichIcons.Monitor else RichIcons.Speaker, null, tint = c.ink, modifier = Modifier.padding(start = 8.dp).size(15.dp))
                                    Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                        Body(if (o == null) "Windows default" else shortOutput(o), size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
                                        Body(if (on) "In use · shared mode" else (o ?: "Follows Windows"), size = 11.sp)
                                    }
                                    if (on) Icon(RichIcons.Check, null, tint = c.accent, modifier = Modifier.padding(end = 8.dp).size(14.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupCard(icon: ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalHarmonyColors.current
    RCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = c.accent, modifier = Modifier.size(15.dp))
                Heading(title, 16.sp, Modifier.padding(start = 8.dp))
            }
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
fun SetupRow(title: String, detail: String?, last: Boolean = false, trailing: @Composable () -> Unit) {
    val c = LocalHarmonyColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Body(title, size = 13.sp, weight = FontWeight.SemiBold, color = c.ink)
            if (detail != null) Body(detail, size = 12.sp, maxLines = 3)
        }
        Row(verticalAlignment = Alignment.CenterVertically) { trailing() }
    }
    if (!last) HLine()
}
