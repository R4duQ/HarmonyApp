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

private const val H = ClarityStudio.HEADER
private const val N = ClarityStudio.BANDS

private fun scaleLog(f: Float, max: Float) = (ln(f.coerceIn(20f, max) / 20) / ln(max / 20)).coerceIn(0f,1f)
private fun frequency(x: Float, max: Float) = 20 * (max / 20).pow(x.coerceIn(0f,1f))

/** Sample levels are taken before and after the Studio stage. Peak hold is
 * maintained by the audio engine so peaks are not missed between UI frames. */
@Composable
private fun Peaks(data: FloatArray, event: Int) {
    val c = Colors.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.panel)
        .clickable(role = Role.Button, onClickLabel = "Clear held peaks") { StudioSession.resetPeaks() }
        .padding(12.dp).testTag("studio_peak_hold"),
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for (pair in 0..1) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Label(if (pair == 0) "IN  ·  dBFS" else "OUT  ·  dBFS", color = c.low, size = 10, bold = true)
                for (ch in 0 until if (data[1] == 1f) 1 else 2) {
                    val k = pair * 2 + ch
                    val value = data[12 + k]
                    val held = data[16 + k]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Label(if (data[1] == 1f) "M" else if (ch == 0) "L" else "R", color = c.low, size = 10)
                        Canvas(Modifier.weight(1f).padding(horizontal = 6.dp).height(7.dp)) {
                            val x = ((value + 60) / 60).coerceIn(0f,1f)
                            drawRect(c.line)
                            if (event > 0) {
                                drawRect(if (value >= -1f) c.hot else c.accent, size = Size(size.width * x, size.height))
                                if (held > -12f) {
                                    val at = ((held + 60) / 60).coerceIn(0f,1f) * size.width
                                    drawLine(c.hot, Offset(at, 0f), Offset(at, size.height), 2.dp.toPx())
                                }
                            }
                        }
                        Label(if (value <= -120 || event == 0) "−∞" else decimal(value), color = c.fg, mono = true, size = 11)
                    }
                }
            }
        }
    }
}

@Composable
private fun Readout(data: FloatArray, tick: Int, s: ClarityStudio, focus: Dial?, scale: Int,
                    zoom: (Int) -> Unit, setLimit: (Dial, Float) -> Unit, showMask: Boolean, expanded: Boolean) {
    val c = Colors.current
    val max = if (data[0] > 0f) minOf(20000f, data[0] * 0.5f) else 20000f
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val style = remember(c) { TextStyle(color = c.low, fontFamily = FontFamily.Monospace, fontSize = 10.sp) }
    var cursor by remember { mutableStateOf<Offset?>(null) }
    var drag by remember { mutableStateOf<Dial?>(null) }
    val handles by rememberUpdatedState(s)
    val onLimit by rememberUpdatedState(setLimit)
    val zoomBy by rememberUpdatedState(zoom)
    val labels = remember { listOf(20f,50f,100f,200f,500f,1000f,2000f,5000f,10000f,20000f) }
    val left = 51.dp
    val right = 18.dp
    val top = 23.dp
    val bottom = 32.dp
    var ticks by remember { mutableFloatStateOf(0f) }
    val graphShape = RoundedCornerShape(14.dp)
    Box(Modifier.fillMaxWidth().height(if (expanded) 352.dp else 230.dp)
        .clip(graphShape).background(c.panel).border(1.dp, c.line, graphShape)) {
        Canvas(Modifier.fillMaxSize().testTag("studio_graph").semantics {
            contentDescription = "Applied equalization. ±$scale dB. Limit A ${s.aHz} Hz, limit B ${s.bHz} Hz"
            customActions = listOf(CustomAccessibilityAction("Zoom in") { zoomBy(-1); true },
                CustomAccessibilityAction("Zoom out") { zoomBy(1); true })
        }.wheel { amount ->
            ticks += amount
            if (abs(ticks) >= 1f) { zoomBy(if (ticks > 0) -1 else 1); ticks = 0f }
        }.pointerInput(max) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val width = (size.width - left.toPx() - right.toPx()).coerceAtLeast(1f)
                val height = (size.height - top.toPx() - bottom.toPx()).coerceAtLeast(1f)
                val ax = left.toPx() + scaleLog(handles.aHz, max) * width
                val bx = left.toPx() + scaleLog(handles.bHz, max) * width
                val xa = abs(down.position.x - ax)
                val xb = abs(down.position.x - bx)
                val axis = down.position.x < left.toPx() - 11.dp.toPx()
                val choice = when {
                    axis || minOf(xa, xb) > 17.dp.toPx() -> null
                    abs(xa-xb) < 3.dp.toPx() -> if (down.position.y < size.height / 2f) Dial.A else Dial.B
                    xa < xb -> Dial.A
                    else -> Dial.B
                }
                drag = choice
                var last = down.position.y
                var zoomed = false
                down.consume()
                while (true) {
                    val e = awaitPointerEvent()
                    val pt = e.changes.firstOrNull { it.id == down.id } ?: break
                    if (!pt.pressed) {
                        if (axis && !zoomed) zoomBy(0)
                        break
                    }
                    val x = ((pt.position.x - left.toPx()) / width).coerceIn(0f,1f)
                    val y = ((pt.position.y - top.toPx()) / height).coerceIn(0f,1f)
                    when {
                        axis -> {
                            if (abs(pt.position.y - last) >= 22.dp.toPx()) {
                                zoomBy(if (pt.position.y > last) 1 else -1)
                                last = pt.position.y
                                zoomed = true
                            }
                        }
                        choice != null -> onLimit(choice, frequency(x, max).roundToInt().toFloat())
                        else -> cursor = Offset(x,y)
                    }
                    pt.consume()
                }
                cursor = null
                drag = null
            }
        }) {
            val x0 = left.toPx()
            val x1 = size.width - right.toPx()
            val y0 = top.toPx()
            val y1 = size.height - bottom.toPx()
            val w = x1 - x0
            val h = y1 - y0
            val mid = (y0 + y1) / 2
            fun x(f: Float) = x0 + w * scaleLog(f, max)
            fun y(db: Float) = mid - h * 0.5f * (db / scale).coerceIn(-1f, 1f)
            fun tag(value: String, x: Float, y: Float, color: Color = c.low) {
                val layout = measurer.measure(value, style)
                drawText(layout, color, Offset((x-layout.size.width/2).coerceIn(0f, (size.width-layout.size.width).coerceAtLeast(1f)), y))
            }
            val ax = x(s.aHz)
            val bx = x(s.bHz)
            val crossed = s.aHz > s.bHz
            val blur = maxOf(5.dp.toPx(), w * 0.035f)
            fun shade(l: Float, r: Float, fadeLeft: Boolean, fadeRight: Boolean) {
                if (r <= l) return
                val d = minOf(blur, (r-l) / 2)
                val shadow = c.hot.copy(alpha = .115f)
                val a = if (fadeLeft) l+d else l
                val b = if (fadeRight) r-d else r
                if (b > a) drawRect(shadow, Offset(a,y0), Size(b-a,h))
                if (fadeLeft) drawRect(Brush.horizontalGradient(listOf(Color.Transparent,shadow),l,a),Offset(l,y0),Size(d,h))
                if (fadeRight) drawRect(Brush.horizontalGradient(listOf(shadow,Color.Transparent),b,r),Offset(b,y0),Size(d,h))
            }
            if (crossed) shade(bx,ax,true,true) else { shade(x0,ax,false,true); shade(bx,x1,true,false) }
            val compact = w < 420.dp.toPx()
            for ((i,f) in labels.withIndex()) if (f <= max) {
                val at = x(f)
                drawLine(c.line.copy(alpha = .55f),Offset(at,y0),Offset(at,y1))
                if (!compact || i % 2 == 0) tag(hzLabel(f), at, y1+6.dp.toPx())
            }
            for (i in -2..2) {
                val row = y(scale*i/2f)
                drawLine(if (i == 0) c.low else c.line.copy(alpha = .7f), Offset(x0,row), Offset(x1,row))
                if (i % 2 == 0) tag((if (i>0) "+" else "")+(scale*i/2),x0-16.dp.toPx(),row-6.dp.toPx())
            }
            if (tick != 0 && data[H] > 0) {
                if (showMask) {
                    for (line in 2..3) {
                        val path = Path()
                        for (i in 0 until N) {
                            val px = x(data[H+i])
                            val py = y1 - ((data[H+line*N+i]+100)/100f).coerceIn(0f,1f)*h
                            if (i==0) path.moveTo(px,py) else path.lineTo(px,py)
                        }
                        drawPath(path, (if (line == 2) c.blue else c.hot).copy(alpha=.56f), style=Stroke(1.2.dp.toPx()))
                    }
                }
                val curve = Path()
                val area = Path().apply { moveTo(x0,mid) }
                for (i in 0 until N) {
                    val px=x(data[H+i])
                    val py=y(data[H+N+i])
                    if (i == 0) curve.moveTo(px,py) else curve.lineTo(px,py)
                    area.lineTo(px,py)
                }
                area.lineTo(x(data[H+N-1]), mid)
                area.close()
                drawPath(area,c.accent.copy(alpha=.14f))
                drawPath(curve,c.accent,style=Stroke(2.dp.toPx(),cap=StrokeCap.Round))
                for (i in 0..2) {
                    val xx=if (i==2) 7.dp.toPx() else 15.dp.toPx()
                    val meter = if (i==2) data[10]*scale else data[8+i]
                    val col=when(i) {0->c.accent;1->c.hot;else->c.blue}
                    val match=focus==listOf(Dial.Recover,Dial.Tame,Dial.Bias)[i]
                    drawLine(col.copy(alpha=if(match) 1f else .78f),Offset(xx,mid),Offset(xx,y(meter)),
                        (if (match) 6 else 4).dp.toPx(),StrokeCap.Round)
                }
                val barY=size.height-5.dp.toPx()
                val centre=(x0+x1)/2
                drawLine(c.line,Offset(x0,barY),Offset(x1,barY),2.dp.toPx())
                drawLine(c.accent,Offset(centre,barY),Offset(centre+w/2*(data[11]/20).coerceIn(-1f,1f),barY),
                    (if(focus==Dial.Brighten) 5 else 3).dp.toPx(),StrokeCap.Round)
            }
            for (d in listOf(Dial.A,Dial.B)) {
                val at = if(d==Dial.A) ax else bx
                val col = if(d==Dial.A) c.accent else c.hot
                drawLine(col, Offset(at,y0),Offset(at,y1), (if (drag == d) 3 else 1).dp.toPx())
                drawCircle(col,4.dp.toPx(),Offset(at, if (d==Dial.A) y0 else y1))
                tag(d.name,at,if (abs(ax-bx)<20.dp.toPx() && d==Dial.B) y1-19.dp.toPx() else 4.dp.toPx(), col)
            }
            cursor?.let { pos ->
                val px = x0 + pos.x*w
                val py = y0 + pos.y*h
                drawLine(c.fg,Offset(px,y0),Offset(px,y1))
                drawLine(c.fg,Offset(x0,py),Offset(x1,py))
            }
        }
        val point = cursor
        val selected = drag
        val text = when {
            point != null -> frequency(point.x,max).roundToInt().toString()+" Hz  ·  "+decimal((1-2*point.y)*scale)+" dB"
            selected != null -> selected.name+"  "+selected.read(s).roundToInt()+" Hz"
            else -> null
        }
        if (text != null) Label(text, Modifier.align(Alignment.TopCenter).padding(top=10.dp)
            .background(c.bg, RoundedCornerShape(8.dp)).padding(8.dp), mono = true, size = 12)
    }
}

@Composable
internal fun Monitor(
    s: ClarityStudio, enabled: Boolean, focus: Dial?, scale: Int,
    zoom: (Int) -> Unit, limit: (Dial, Float) -> Unit, mask: Boolean,
    expanded: Boolean, poll: (FloatArray) -> Boolean, status: () -> String,
) {
    val c = Colors.current
    val currentPoll by rememberUpdatedState(poll)
    val currentStatus by rememberUpdatedState(status)
    val read = remember { FloatArray(ClarityStudio.READOUT) }
    val display = remember { FloatArray(ClarityStudio.READOUT) }
    var tick by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf("") }
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(enabled, s.refreshHz) {
        var lastFrame = -1f
        var waiting = 0
        while (true) {
            info = currentStatus()
            if (enabled && currentPoll(read) && read[0] > 0) {
                if (read[24] == lastFrame) waiting++ else waiting = 0
                lastFrame = read[24]
                idle = waiting > s.refreshHz / 2
                if (!idle || tick == 0) {
                    read.copyInto(display)
                    tick++
                }
            } else {
                if (!enabled || ++waiting > s.refreshHz / 2) { tick = 0; idle = true }
            }
            delay(if (enabled) (1000L / s.refreshHz) else 240L)
        }
    }
    val valid = tick != 0 && enabled && display[23] > 0.5f && display[2] > 0
    val sessionBypassed = rememberSessionBypassed()
    val mode = StudioMode.entries.getOrNull(display[3].toInt()) ?: StudioMode.Standard
    val quality = StudioQuality.entries.getOrNull(display[4].toInt()) ?: StudioQuality.Normal
    val pending = valid && (s.mode != mode || mode == StudioMode.Standard && s.realtime != quality)
    val line = when {
        !enabled -> "Off"
        !valid || idle -> "Waiting for audio"
        sessionBypassed -> "Session Bypassed"
        s.bypass -> "Bypass · matched"
        display[7] == 0f -> "No signal"
        !s.hasCorrection -> "Neutral"
        else -> "Processing"
    }
    val details = if (!valid) "" else {
        val ms = display[2]*1000/display[0]
        val active = if (mode == StudioMode.Standard) "$mode · $quality" else mode.name
        "$active · "+display[0].toInt()+" Hz · "+display[2].toInt()+" frames · "+decimal(ms,2)+"\u00a0ms"
    }
    val visible = if (valid && !idle) tick else 0
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Label(line, color = c.accent, bold = true, size = 12)
        if (details.isNotBlank()) Label(details, color = c.low, size = 12)
        if (enabled && !s.hasCorrection) Label("Choose a preset or raise Recover and Tame to hear a change.", color = c.low, size = 12)
        if (pending) Label("New mode or quality applies when the stream restarts.", color = c.hot, size = 12)
        Readout(display, visible, s, focus, scale, zoom, limit, mask, expanded)
        val match = if (visible == 0) "—" else decimal(display[5])+" dB"
        Label((if (s.aHz > s.bHz) "Outside limits" else if (s.aHz == s.bHz) "Range closed" else "Inside limits") +
            "   ·   Match $match   ·   Gain "+decimal(if (visible == 0) s.gainDb else display[27],2)+" dB", color = c.low, size = 12)
        if (mask) Label("Blue · input level     Coral · masking threshold     −100 to 0 dB", color = c.low, size = 11)
        Peaks(display, visible)
        if (info.isNotBlank()) Label(info, color = c.low, size = 12)
    }
}
