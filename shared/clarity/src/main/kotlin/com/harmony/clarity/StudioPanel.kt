@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.harmony.clarity

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harmony.core.model.*
import java.util.Locale
import kotlin.math.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Starting points shared by both players. Leave the user's listening level,
 * limits, mode and reference untouched when changing the character. */
private enum class StartingPoint(val recover: Float, val tame: Float, val bias: Float = 0f, val brighten: Float = 0f) {
    Gentle(30f, 30f),
    Balanced(50f, 50f),
    Detail(80f, 35f, 30f, 15f),
    Smooth(25f, 80f, -30f, -10f),
    Warm(40f, 50f, brighten = -45f),
    Airy(60f, 40f, 10f, 45f);

    fun applyTo(s: ClarityStudio) = s.copy(recover = recover, tame = tame, bias = bias, brighten = brighten)
}

@Composable
fun rememberSessionBypassed(): Boolean {
    var value by remember { mutableStateOf(StudioSession.bypassed) }
    DisposableEffect(Unit) {
        val unsubscribe = StudioSession.observe { value = it }
        onDispose(unsubscribe)
    }
    return value
}

/** The same editor, scales and numerical units on both devices. */
@Composable
fun StudioPanel(
    initial: ClarityStudio, enabled: Boolean, dark: Boolean, mobile: Boolean, version: String,
    update: (ClarityStudio) -> Unit, poll: (FloatArray) -> Boolean, status: () -> String,
    choose: ((String) -> Unit) -> Unit, close: () -> Unit,
) {
    var s by remember { mutableStateOf(initial.safe()) }
    val pending = remember { ArrayDeque<ClarityStudio>() }
    var axis by remember { mutableIntStateOf(initial.axisDb) }
    var showInfo by remember { mutableStateOf(false) }
    var showPresets by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var mask by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var fine by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<Dial?>(null) }
    var editing by remember { mutableStateOf<Dial?>(null) }
    val bypassAll = rememberSessionBypassed()
    val previous = remember { mutableStateMapOf<Dial, Float>() }
    val currentUpdate by rememberUpdatedState(update)
    val external = initial.safe()
    LaunchedEffect(external) {
        val idx = pending.indexOf(external)
        if (idx >= 0) {
            repeat(idx + 1) { pending.removeFirst() }
        } else if (external != s) {
            pending.clear()
            s = external
        }
    }
    val color = remember(dark, s.mode) { Ink(dark, s.mode) }
    val c = color
    fun set(next: ClarityStudio) {
        val safe = next.safe()
        if (safe == s) return
        if (pending.size >= 64) pending.removeFirst()
        pending.addLast(safe)
        s = safe
        currentUpdate(safe)
    }
    fun zero(d: Dial) {
        val value = d.read(s)
        val restore = if (value == d.home) previous[d] ?: d.home else {
            previous[d] = value
            d.home
        }
        set(d.set(s, restore))
    }
    fun session() {
        StudioSession.toggle()
    }
    fun zoom(delta: Int) {
        val all = ClarityStudio.AXES
        val i = all.indexOf(axis)
        axis = all[if (delta == 0) (i+1) % all.size else (i + delta).coerceIn(all.indices)]
    }
    @Composable fun dial(d: Dial, modifier: Modifier) {
        Knob(d, s, focus == d, fine, modifier, { focus = d }, { focus = d; editing = d },
            { zero(d) }) { set(d.set(s, it)) }
    }
    @Composable fun group(ds: List<Dial>, columns: Int) {
        for (row in ds.chunked(columns)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                for (d in row) key(d) { dial(d, Modifier.weight(1f)) }
            }
        }
    }

    CompositionLocalProvider(Colors provides color, Target provides if (mobile) 48 else 36) {
        Column(Modifier.fillMaxSize().background(c.bg).testTag("studio_panel")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label("Clarity", color = c.fg, bold = true, size = 21)
                    Label("HARMONY  /  ${s.mode.name.uppercase()}", color = c.accent, size = 10, mono = true)
                }
                Chip("Info", showInfo, "studio_info") {
                    showInfo = !showInfo
                    if (showInfo) scope.launch { scroll.scrollTo(0) }
                }
                Chip("Done", tag = "studio_close") { close() }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            // Pinned so the editor stays within reach even for A/B or a
            // sidechain offset at the bottom of a scrolled phone screen.
            editing?.let { d ->
                key(d) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        NumberEntry(d, s, { set(d.set(s, it)); editing = null }, { editing = null })
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(if (mobile) 12.dp else 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (bypassAll) {
                    var pulse by remember { mutableStateOf(true) }
                    LaunchedEffect(s.reduceMotion) {
                        while (!s.reduceMotion) { delay(650); pulse = !pulse }
                    }
                    Chip("Session Bypassed  ·  Restore", pulse || s.reduceMotion, "studio_restore_session",
                        danger = true, modifier = Modifier.fillMaxWidth()) { session() }
                }
                if (showInfo) {
                    Options(version, s, ::set)
                }
                Strip {
                    for (mode in StudioMode.entries) Chip(mode.name, s.mode == mode, "studio_mode_" + mode.name) {
                        set(s.copy(mode = mode))
                    }
                    Chip(if (s.simple) "Advanced" else "Simple", tag = "studio_view") {
                        editing = null
                        focus = null
                        set(s.copy(simple = !s.simple))
                    }
                    Chip("Presets", showPresets, "studio_presets") { showPresets = !showPresets }
                }
                if (showPresets) {
                    Strip {
                        for (p in StartingPoint.entries) Chip(p.name, s == p.applyTo(s), "studio_preset_" + p.name) {
                            editing = null
                            focus = null
                            set(p.applyTo(s))
                            showPresets = false
                        }
                    }
                }
                val main = if (s.simple) listOf(Dial.Intensity, Dial.Balance)
                    else listOf(Dial.Recover, Dial.Tame, Dial.Bias, Dial.Brighten, Dial.Boost)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val wide = maxWidth >= 710.dp
                    val regular = maxWidth >= 415.dp
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        group(if (wide) main else main + Dial.Gain,
                            if (wide) main.size else if (regular) 3 else 2)
                        if (focus != null) {
                            val d = focus!!
                            Strip {
                                Chip(if (d.read(s) == d.home && previous.containsKey(d)) "Restore " + d.title else "Reset " + d.title,
                                    tag = "studio_home") { zero(d) }
                                Chip("Fine", fine, "studio_fine") { fine = !fine }
                                for (sign in listOf(-1,1)) Chip(if (sign > 0) "+" else "−", tag = if (sign > 0) "studio_inc" else "studio_dec") {
                                    set(d.set(s, d.read(s) + sign * d.step(fine || s.mode == StudioMode.Master)))
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Monitor(s, enabled, focus, axis, ::zoom, { d, value -> set(d.set(s, value)) }, mask, expanded, poll, status)
                            }
                            if (wide) {
                                Column(Modifier.width(142.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    dial(Dial.Gain, Modifier.fillMaxWidth())
                                    Bypass(s, bypassAll, { set(s.copy(bypass = !s.bypass)) }, ::session)
                                    Chip("Reset all", tag = "studio_reset", modifier = Modifier.fillMaxWidth()) {
                                        editing = null; focus = null; set(s.reset()); previous.clear(); axis = s.axisDb
                                    }
                                }
                            }
                        }
                        if (!wide) {
                            Strip {
                                Bypass(s, bypassAll, { set(s.copy(bypass = !s.bypass)) }, ::session)
                                Chip("Reset all", tag = "studio_reset") {
                                    editing = null; focus = null; set(s.reset()); previous.clear(); axis = s.axisDb
                                }
                            }
                        }
                        Strip {
                            Chip("±$axis dB", tag = "studio_zoom") { zoom(0) }
                            Chip("Masking", mask, "studio_mask") { mask = !mask }
                            Chip(if (expanded) "Compact" else "Expand", expanded, "studio_expand") { expanded = !expanded }
                        }
                        group(listOf(Dial.A, Dial.B),2)
                        Label("Drag A and B across each other to process the outside range. Tap a value to enter a number.", color = c.low, size = 12)
                    }
                }
                Label("Analysis source", bold = true, size = 15)
                Strip {
                    Chip("Main", !s.sidechain, "studio_main") { set(s.copy(sidechain = false)) }
                    Chip("Sidechain", s.sidechain, "studio_side") { set(s.copy(sidechain = true)) }
                    Chip("Choose WAV", tag = "studio_choose") {
                        choose { path -> set(s.copy(sideFile = path, sidechain = true)) }
                    }
                    if (s.sideFile.isNotEmpty()) Chip("Remove") { set(s.copy(sideFile = "", sidechain = false)) }
                }
                if (s.sidechain) {
                    if (s.sideFile.isEmpty()) Label("No reference connected · using Main", color = c.hot)
                    else Label(s.sideFile.substringAfterLast('/').substringAfterLast('\\').takeLast(70), color = c.low)
                    dial(Dial.OffsetMs, Modifier.fillMaxWidth())
                    Label("Only the main track is audible. Positive offset delays the reference. The reference stays silent after its end.", color = c.low, size = 12)
                }
                Label("Tap the meters to clear held peaks above −12 dBFS. Gain is applied after loudness matching.", color = c.low, size = 12)
                if (mobile) Label("Slide a control left or right to adjust it. Tap to enter a value or switch on Fine.", color = c.low, size = 12)
                else Label("Drag vertically or scroll. Alt + click resets or restores. Shift slows the drag and speeds it up in Master. Use ↑ and ↓ for small changes.", color = c.low, size = 12)
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun Bypass(s: ClarityStudio, all: Boolean, toggle: () -> Unit, session: () -> Unit) {
    var shift by remember { mutableStateOf(false) }
    Chip(if (all) "Restore" else if (s.bypass) "Bypassed" else "Bypass", s.bypass || all, "studio_bypass",
        modifier = Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                shift = currentEvent.keyboardModifiers.isShiftPressed
            }
        }) {
        if (all || shift) session() else toggle()
        shift = false
    }
    Chip("Session", all, "studio_session", danger = all) { session() }
}

@Composable
private fun NumberEntry(d: Dial, s: ClarityStudio, apply: (Float) -> Unit, cancel: () -> Unit) {
    val c = Colors.current
    val current = decimal(d.read(s),2)
    var entry by remember(d) { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(current, androidx.compose.ui.text.TextRange(0, current.length))) }
    val focus = remember { FocusRequester() }
    val v = entry.text.replace(',', '.').trim().toFloatOrNull()?.takeIf { it.isFinite() && it in d.low..d.high }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(d.title+"   ·   "+decimal(d.low)+" to "+decimal(d.high)+" "+d.unit, color = if (v == null) c.hot else c.low, size = 12)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(entry, { if(it.text.length <= 14) entry = it }, Modifier.weight(1f)
                .focusRequester(focus).testTag("studio_number")
                .onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) false
                    else when(it.key) {
                        Key.Enter,Key.NumPadEnter -> { v?.let(apply); true }
                        Key.Escape -> { cancel(); true }
                        else -> false
                    }
                }.background(c.panel,RoundedCornerShape(10.dp)).padding(12.dp),
                textStyle = TextStyle(color = c.fg, fontFamily=FontFamily.Monospace,fontSize=17.sp),
                cursorBrush = SolidColor(c.accent), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = if (d.low < 0f) KeyboardType.Text else KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { v?.let(apply) }))
            Chip("Set", v != null, "studio_accept") { v?.let(apply) }
            Chip("Cancel") { cancel() }
        }
    }
    LaunchedEffect(focus) { focus.requestFocus() }
}

@Composable
private fun Options(version: String, s: ClarityStudio, update: (ClarityStudio) -> Unit) {
    val c = Colors.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.panel).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("Harmony $version   ·   Clarity DSP 2", bold = true, size = 15)
        Label("40 auditory bands · linked channels · sample peaks", color = c.low, size = 12)
        if (s.mode == StudioMode.Standard) {
            for (offline in listOf(false, true)) {
                Label(if (offline) "Offline render" else "Realtime playback", bold = true)
                Strip {
                    val current = if (offline) s.offline else s.realtime
                    for (q in StudioQuality.entries) Chip(q.name, current == q,
                        "studio_" + (if (offline) "offline_" else "realtime_") + q.name) {
                        update(if (offline) s.copy(offline = q) else s.copy(realtime = q))
                    }
                }
            }
            Label("Higher quality increases filter selectivity and CPU load. Playback quality changes with the next stream.", color = c.low, size = 12)
        } else Label(if (s.mode == StudioMode.Live) "Fixed low latency · 2 ms" else "Fixed precision mode · 21 ms", color = c.low)
        Label("Editor size", bold = true)
        Strip { for (z in StudioSize.entries) Chip(z.name, s.size == z) { update(s.copy(size = z)) } }
        Label("Graph refresh", bold = true)
        Strip { for (n in ClarityStudio.REFRESH) Chip("$n Hz", s.refreshHz == n) { update(s.copy(refreshHz = n)) } }
        Label("Starting scale", bold = true)
        Strip { for (n in ClarityStudio.AXES) Chip("±$n", s.axisDb == n) { update(s.copy(axisDb = n)) } }
        Chip("Reduce motion", s.reduceMotion) { update(s.copy(reduceMotion = !s.reduceMotion)) }
        Label("Size and starting scale apply when the editor next opens. Zooming the graph does not change the default.", color = c.low, size = 12)
        Label("Recover reveals masked detail. Tame limits dominant bands. Bias changes the area assigned to each. Brighten favours higher or lower registers while either is active. Boost changes the perceived tonal balance independently.", color = c.low, size = 12)
    }
}
