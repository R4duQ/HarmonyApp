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

internal class Ink(dark: Boolean, mode: StudioMode) {
    val bg = if (dark) Color(0xff10151e) else Color(0xfff5f7fb)
    val panel = if (dark) Color(0xff19202c) else Color.White
    val fg = if (dark) Color(0xfff2f6fc) else Color(0xff152136)
    val low = if (dark) Color(0xffa7b5ca) else Color(0xff475970)
    val line = if (dark) Color(0xff364254) else Color(0xffd5deeb)
    val accent = when (mode) {
        StudioMode.Standard -> if (dark) Color(0xff69e4d1) else Color(0xff006b61)
        StudioMode.Live -> if (dark) Color(0xffffbd77) else Color(0xff954407)
        StudioMode.Master -> if (dark) Color(0xffc7adff) else Color(0xff6849ac)
    }
    val hot = if (dark) Color(0xffff987f) else Color(0xffa83821)
    val blue = if (dark) Color(0xff83bcff) else Color(0xff235ab3)
}
internal val Colors = staticCompositionLocalOf { Ink(true, StudioMode.Standard) }
internal val Target = staticCompositionLocalOf { 48 }
internal fun decimal(x: Float, places: Int = 1): String =
    String.format(Locale.US, "%." + places + "f", x).removeSuffix(".0")
internal fun hzLabel(x: Float) = if (x >= 1000f) decimal(x / 1000f, 2).trimEnd('0').trimEnd('.') + "k" else x.roundToInt().toString()

@Composable
internal fun Label(value: String, modifier: Modifier = Modifier, color: Color = Colors.current.fg,
                   size: Int = 13, bold: Boolean = false, mono: Boolean = false) {
    Text(value, modifier, color = color, fontSize = size.sp, lineHeight = (size + 5).sp,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif)
}

@Composable
internal fun Chip(name: String, selected: Boolean = false, tag: String = "", danger: Boolean = false,
                  modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = Colors.current
    val tint = if (danger) c.hot else c.accent
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.sizeIn(minWidth = Target.current.dp, minHeight = Target.current.dp).clip(shape)
        .background(if (selected) tint.copy(alpha = 0.13f) else c.panel)
        .border(1.dp, if (selected) tint.copy(alpha = .65f) else c.line, shape)
        .then(if (tag.isEmpty()) Modifier else Modifier.testTag(tag))
        .semantics { this.selected = selected }
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center) {
        Label(name, color = if (selected || danger) tint else c.fg, bold = selected, size = 12)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Strip(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
}

internal enum class Dial(val title: String, val low: Float, val high: Float, val unit: String = "%") {
    Recover("Recover", 0f, 200f), Tame("Tame", 0f, 200f),
    Bias("Bias", -100f, 100f), Brighten("Brighten", -100f, 100f),
    Boost("Boost", -50f, 50f, "dB"), Gain("Gain", -24f, 24f, "dB"),
    Intensity("Intensity", 0f, 100f), Balance("Balance", -100f, 100f),
    A("Limit A", 20f, 20000f, "Hz"), B("Limit B", 20f, 20000f, "Hz"),
    OffsetMs("Offset", -10000f, 10000f, "ms");

    fun read(s: ClarityStudio) = when (this) {
        Recover -> s.recover; Tame -> s.tame; Bias -> s.bias; Brighten -> s.brighten
        Boost -> s.boostDb; Gain -> s.gainDb; Intensity -> s.intensity; Balance -> s.balance
        A -> s.aHz; B -> s.bHz; OffsetMs -> s.offsetMs
    }

    fun set(s: ClarityStudio, x: Float): ClarityStudio = when (this) {
        Recover -> s.copy(recover = x); Tame -> s.copy(tame = x); Bias -> s.copy(bias = x)
        Brighten -> s.copy(brighten = x); Boost -> s.copy(boostDb = x); Gain -> s.copy(gainDb = x)
        Intensity -> s.macro(x, s.balance); Balance -> s.macro(s.intensity, x)
        A -> s.copy(aHz = x); B -> s.copy(bHz = x); OffsetMs -> s.copy(offsetMs = x)
    }
    val home get() = when (this) { A -> 20f; B -> 20000f; else -> 0f }
    fun step(master: Boolean) = when (unit) {
        "Hz" -> 1f
        "dB", "ms" -> if (master) 0.01f else 0.1f
        else -> if (master) 0.1f else 1f
    }
}

@Composable
internal fun Modifier.wheel(onWheel: (Float) -> Unit): Modifier {
    val currentWheel by rememberUpdatedState(onWheel)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                if (ev.type == PointerEventType.Scroll) {
                    val change = ev.changes.first()
                    val distance = change.scrollDelta.y
                    if (distance != 0f) {
                        change.consume()
                        currentWheel(-distance)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Knob(dial: Dial, s: ClarityStudio, focused: Boolean, fine: Boolean,
                  modifier: Modifier, focus: () -> Unit, edit: () -> Unit, restore: () -> Unit,
                  publish: (Float) -> Unit) {
    val c = Colors.current
    val value = dial.read(s)
    val master = s.mode == StudioMode.Master
    val step = dial.step(master || fine)
    val current by rememberUpdatedState(value)
    val onPublish by rememberUpdatedState(publish)
    val toggle by rememberUpdatedState(restore)
    val onFocus by rememberUpdatedState(focus)
    val open by rememberUpdatedState(edit)
    val requester = remember { FocusRequester() }
    val adjust by rememberUpdatedState<(Float, Float) -> Unit> { v, quantum ->
        val rounded = (v / quantum).roundToInt() * quantum
        onPublish(rounded.coerceIn(dial.low, dial.high))
    }
    val color = when (dial) { Dial.Tame, Dial.B -> c.hot; Dial.Bias -> c.blue; else -> c.accent }
    val shape = RoundedCornerShape(12.dp)
    var wheelAccumulator by remember { mutableFloatStateOf(0f) }
    var wheelTime by remember { mutableLongStateOf(0L) }
    var wheelValue by remember { mutableFloatStateOf(0f) }
    Column(modifier.clip(shape).background(c.panel)
        .border(1.dp, if (focused) color else c.line, shape).testTag("studio_" + dial.name.lowercase())
        .semantics {
            contentDescription = dial.title
            stateDescription = decimal(value, 2) + " " + dial.unit
            progressBarRangeInfo = ProgressBarRangeInfo(value, dial.low..dial.high, 0)
            setProgress { v -> adjust(v, step); true }
            onClick("Enter value") { open(); true }
            customActions = listOf(CustomAccessibilityAction("Reset or restore") { toggle(); true })
        }
        .focusRequester(requester)
        .onPreviewKeyEvent {
            if (it.type != KeyEventType.KeyDown) false
            else when (it.key) {
                Key.DirectionUp -> { onFocus(); adjust(current + step, step); true }
                Key.DirectionDown -> { onFocus(); adjust(current - step, step); true }
                Key.Enter, Key.NumPadEnter -> { open(); true }
                Key.Zero -> { if (it.isAltPressed) toggle() else open(); true }
                else -> false
            }
        }.focusable()
        .wheel { amount ->
            onFocus()
            val now = System.nanoTime()
            if (now - wheelTime > 200_000_000L || wheelTime == 0L) {
                wheelAccumulator = 0f
                wheelValue = current
            }
            wheelTime = now
            wheelAccumulator += amount
            val n = wheelAccumulator.toInt()
            if (n != 0) {
                wheelAccumulator -= n
                wheelValue = (wheelValue + n * step).coerceIn(dial.low, dial.high)
                adjust(wheelValue, step)
            }
        }
        .pointerInput(dial, master, fine) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val touch = down.type == PointerType.Touch
                if (!touch) { requester.requestFocus(); onFocus(); down.consume() }
                val alt = currentEvent.keyboardModifiers.isAltPressed
                val initial = current
                var moved = false
                while (true) {
                    val event = awaitPointerEvent()
                    val move = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!move.pressed) {
                        if (!moved && !move.isConsumed) { if (alt) toggle() else open() }
                        move.consume()
                        break
                    }
                    if (move.isConsumed) break
                    val delta = move.position - down.position
                    val distance = if (touch) delta.x else -delta.y
                    if (!moved && touch && abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) > abs(delta.x)) {
                        // Leave vertical scrolling to the editor on a phone.
                        break
                    }
                    if (!moved && abs(distance) > (if (touch) viewConfiguration.touchSlop else 2.dp.toPx())) {
                        moved = true
                        onFocus()
                    }
                    if (moved) {
                        val shift = event.keyboardModifiers.isShiftPressed
                        val precision = when {
                            master && shift -> 1f
                            fine || shift || master -> 0.1f
                            else -> 1f
                        }
                        val next = if (dial.unit == "Hz") initial * exp(distance / 68.dp.toPx() * precision)
                            else initial + distance * (dial.high - dial.low) / 232.dp.toPx() * precision
                        adjust(next, dial.step(master || fine || shift))
                    }
                    if (moved || !touch) move.consume()
                }
            }
        }.padding(horizontal = 11.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(dial.title, color = if (focused) color else c.low, bold = true, size = 12)
        val digits = if (dial.unit == "Hz") 0 else if (master || dial.unit == "dB") 2 else 1
        val formatted = if (dial.unit == "Hz") hzLabel(value) else decimal(value, digits)
        Label(formatted + if (dial.unit == "%") "%" else " " + dial.unit, bold = true, mono = true, size = 16)
        Canvas(Modifier.padding(top = 4.dp).fillMaxWidth().height(5.dp)) {
            val mid = (dial.home - dial.low) / (dial.high - dial.low)
            val u = if (dial.unit == "Hz") ln(value / 20) / ln(1000f) else (value - dial.low) / (dial.high - dial.low)
            drawLine(c.line, Offset(0f, center.y), Offset(size.width, center.y), 3.dp.toPx(), StrokeCap.Round)
            drawLine(color, Offset(size.width * mid, center.y), Offset(size.width * u, center.y), 3.dp.toPx(), StrokeCap.Round)
            drawCircle(color, 3.dp.toPx(), Offset(size.width * u, center.y))
        }
    }
}
