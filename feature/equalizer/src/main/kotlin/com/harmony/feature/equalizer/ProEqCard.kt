package com.harmony.feature.equalizer

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.harmony.core.model.EqImport
import com.harmony.core.model.EqSettings
import com.harmony.core.model.Parametric
import com.harmony.core.model.PeqBand
import com.harmony.core.model.PeqType
import com.harmony.core.model.ProEq
import com.harmony.core.ui.component.EditorialPalette
import com.harmony.core.ui.component.EditorialSwitch
import com.harmony.core.ui.room.RoomChip
import com.harmony.core.ui.theme.RoomColors
import com.harmony.core.ui.theme.RoomType
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Steps on the graph's log axis, 20 Hz to 20 kHz. */
private val GRID_HZ = Parametric.logGrid(140)

/** Room above and below ±12 dB, for bands that add up. */
private const val GRAPH_DB = 15f

/** An AutoEQ file is a few kilobytes; anything much bigger isn't one. */
private const val MAX_IMPORT_CHARS = 200_000

private fun xOf(hz: Float) = (ln(hz / 20f) / ln(1000f)).coerceIn(0f, 1f)
private fun hzOf(x: Float) = 20f * 1000f.pow(x.coerceIn(0f, 1f))
private fun shownGain(b: PeqBand) = if (b.type.hasGain) b.gainDb else 0f

private fun hz(v: Float) =
    if (v >= 1000f) String.format(Locale.ROOT, "%.2f kHz", v / 1000f) else "${v.roundToInt()} Hz"

private fun db(v: Float) = String.format(Locale.ROOT, "%+.1f dB", v).replace('-', '−')

/** The preview on the page's Pro card: just the summed curve. */
@Composable
internal fun ProPreview(pro: ProEq, active: Boolean, room: RoomColors) {
    val curve = remember(pro.bands) { Parametric.curveDb(pro.bands, GRID_HZ) }
    val color = if (active) room.recordLive else room.onRecordMuted.copy(alpha = 0.45f)
    Canvas(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
        drawLine(room.onRecord.copy(alpha = 0.14f), Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
        drawPath(path(curve), color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

private fun DrawScope.yOf(db: Float) = size.height * (0.5f - db.coerceIn(-GRAPH_DB, GRAPH_DB) / (2 * GRAPH_DB))

private fun DrawScope.path(curve: FloatArray) = Path().apply {
    curve.forEachIndexed { i, db ->
        val x = size.width * i / (curve.size - 1)
        if (i == 0) moveTo(x, yOf(db)) else lineTo(x, yOf(db))
    }
}

/** The Pro equalizer: the graph, the selected band, the preamp and import. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProModalContent(
    eq: EqSettings,
    bitPerfect: Boolean,
    palette: EditorialPalette,
    room: RoomColors,
    onPro: (ProEq) -> Unit,
) {
    // Edited here and saved behind: what comes back while saves are still on
    // their way is older than what's on screen, so it waits for them to settle.
    var pro by remember { mutableStateOf(eq.pro) }
    var pending by remember { mutableStateOf<ProEq?>(null) }
    LaunchedEffect(eq.pro, pending) {
        if (pending != null && pending != eq.pro) delay(500)
        pro = eq.pro
        pending = null
    }
    var selected by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var beforeImport by remember { mutableStateOf<ProEq?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun save(next: ProEq) {
        val safe = next.safe()
        pro = safe
        pending = if (safe == eq.pro) null else safe
        onPro(safe)
    }

    /** Any change to the bands is meant to be heard, as on the sliders page. */
    fun edit(bands: List<PeqBand>) {
        beforeImport = null
        message = null
        save(pro.copy(on = true, bands = bands))
    }

    fun change(index: Int, band: PeqBand) = edit(pro.bands.toMutableList().also { it[index] = band })

    suspend fun import(text: String?) {
        val read = text?.let { withContext(Dispatchers.Default) { EqImport.parse(it) } }
        if (read == null) {
            beforeImport = null
            message = "No filters found. Harmony reads Equalizer APO and AutoEQ text."
            return
        }
        val old = pro
        save(ProEq(on = true, bands = read.bands, autoPreamp = true, preampDb = read.preampDb ?: 0f))
        selected = 0
        beforeImport = old
        val count = if (read.bands.size == 1) "1 band" else "${read.bands.size} bands"
        message = (if (read.fitted) "Curve matched with $count" else "$count imported") +
            if (read.skipped > 0) " · ${read.skipped} left out" else ""
    }

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { import(withContext(Dispatchers.IO) { readText(context, uri) }) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (bitPerfect) {
            Text(
                "Bit-perfect USB is on: the DAC gets the file untouched, so these bands aren't heard. Turn it off under Output to use them.",
                style = RoomType.bodySmall,
                color = room.onAmberSoft,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(room.amberSoft)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("eq_pro_bit_perfect"),
            )
        }

        ProGraph(
            bands = pro.bands,
            selected = selected,
            active = eq.enabled && pro.on && !bitPerfect,
            room = room,
            onSelect = { selected = it },
            onMove = { i, f, g ->
                pro.bands.getOrNull(i)?.let { b -> change(i, b.copy(freqHz = f, gainDb = if (b.type.hasGain) g else b.gainDb)) }
            },
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            pro.bands.forEachIndexed { i, _ ->
                RoomChip(
                    "${i + 1}", selected = i == selected, onClick = { selected = i },
                    modifier = Modifier.semantics { contentDescription = "Band ${i + 1}" }.testTag("eq_pro_band_$i"),
                )
            }
            if (pro.bands.size < Parametric.MAX_BANDS) {
                RoomChip(
                    "Add band", selected = false, icon = Icons.Rounded.Add, modifier = Modifier.testTag("eq_pro_add"),
                    onClick = {
                        selected = pro.bands.size
                        edit(pro.bands + PeqBand())
                    },
                )
            }
        }

        pro.bands.getOrNull(selected)?.let { band ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(room.raised)
                    .border(1.dp, room.line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Band ${selected + 1}", style = RoomType.title, color = room.ink, modifier = Modifier.weight(1f))
                    EditorialSwitch(
                        band.on, { change(selected, band.copy(on = it)) }, palette,
                        Modifier.semantics { contentDescription = "Band ${selected + 1} on" },
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PeqType.entries.forEach { type ->
                        RoomChip(type.label, selected = type == band.type, onClick = { change(selected, band.copy(type = type)) })
                    }
                }
                ProSlider("Frequency", hz(band.freqHz), xOf(band.freqHz), 0f..1f, room) {
                    change(selected, band.copy(freqHz = hzOf(it)))
                }
                if (band.type.hasGain) {
                    ProSlider("Gain", db(band.gainDb), band.gainDb, -Parametric.MAX_DB..Parametric.MAX_DB, room) {
                        change(selected, band.copy(gainDb = tenth(it)))
                    }
                }
                val lowQ = ln(0.3f)
                val highQ = ln(Parametric.MAX_Q)
                ProSlider("Q", String.format(Locale.ROOT, "%.2f", band.q), ln(band.q).coerceIn(lowQ, highQ), lowQ..highQ, room) {
                    change(selected, band.copy(q = kotlin.math.exp(it)))
                }
                RoomChip(
                    "Remove band", selected = false, icon = Icons.Rounded.Delete, modifier = Modifier.testTag("eq_pro_remove"),
                    onClick = {
                        val at = selected
                        selected = (at - 1).coerceAtLeast(0)
                        edit(pro.bands.filterIndexed { i, _ -> i != at })
                    },
                )
            }
        }

        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Automatic preamp", style = RoomType.title, color = room.ink)
                    Text(
                        "${db(pro.effectivePreampDb)} · " +
                            if (pro.autoPreamp) "leaves room for the highest boost" else "set by hand",
                        style = RoomType.micro,
                        color = room.muted,
                    )
                }
                EditorialSwitch(
                    checked = pro.autoPreamp,
                    // By hand starts from the level it already had.
                    onCheckedChange = { save(pro.copy(autoPreamp = it, preampDb = if (it) pro.preampDb else pro.effectivePreampDb)) },
                    palette = palette,
                    modifier = Modifier.semantics { contentDescription = "Automatic preamp" }.testTag("eq_pro_auto_preamp"),
                )
            }
            if (!pro.autoPreamp) {
                ProSlider("Preamp", db(pro.preampDb), pro.preampDb, -ProEq.MAX_CUT_DB..0f, room) {
                    save(pro.copy(preampDb = tenth(it)))
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("AutoEQ and Equalizer APO", style = RoomType.title, color = room.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RoomChip(
                    "Open file", selected = false, icon = Icons.Rounded.FileOpen,
                    // Some file managers don't call a .txt text.
                    onClick = { openFile.launch(arrayOf("text/*", "application/octet-stream")) },
                )
                RoomChip(
                    "Paste", selected = false, icon = Icons.Rounded.ContentPaste, modifier = Modifier.testTag("eq_pro_paste"),
                    onClick = {
                        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.take(MAX_IMPORT_CHARS)?.toString()
                        scope.launch { import(text) }
                    },
                )
            }
            message?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(it, style = RoomType.bodySmall, color = room.ink, modifier = Modifier.weight(1f).testTag("eq_pro_message"))
                    beforeImport?.let { old ->
                        TextButton(
                            onClick = { save(old); beforeImport = null; message = null },
                            modifier = Modifier.testTag("eq_pro_undo"),
                        ) { Text("Undo", color = room.amberText) }
                    }
                }
            }
        }

        Text(
            "Drag a numbered point to move its band. Pro takes the place of the ten sliders and of Auto live; both keep their settings for when you turn it off.",
            style = RoomType.bodySmall,
            color = room.muted,
        )
    }
}

private fun tenth(v: Float) = (v * 10).roundToInt() / 10f

private fun readText(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { r ->
        val buffer = CharArray(MAX_IMPORT_CHARS)
        var n = 0
        while (n < buffer.size) {
            val got = r.read(buffer, n, buffer.size - n)
            if (got < 0) break
            n += got
        }
        String(buffer, 0, n)
    }
}.getOrNull()

@Composable
private fun ProSlider(
    label: String,
    shown: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    room: RoomColors,
    onChange: (Float) -> Unit,
) {
    Column {
        Row {
            Text(label, style = RoomType.labelSmall, color = room.ink, modifier = Modifier.weight(1f))
            Text(shown, style = RoomType.caption, color = room.amberText)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.semantics { contentDescription = "$label $shown" }.testTag("eq_pro_${label.lowercase(Locale.ROOT)}"),
            colors = SliderDefaults.colors(thumbColor = room.amber, activeTrackColor = room.amber, inactiveTrackColor = room.line),
        )
    }
}

@Composable
private fun ProGraph(
    bands: List<PeqBand>,
    selected: Int,
    active: Boolean,
    room: RoomColors,
    onSelect: (Int) -> Unit,
    onMove: (index: Int, freqHz: Float, gainDb: Float) -> Unit,
) {
    val curves = remember(bands) { bands.map { Parametric.curveDb(it, GRID_HZ) } }
    val sum = remember(curves) { FloatArray(GRID_HZ.size) { i -> curves.sumOf { it[i].toDouble() }.toFloat() } }
    val measurer = rememberTextMeasurer()
    val latest by rememberUpdatedState(bands)
    val select by rememberUpdatedState(onSelect)
    val move by rememberUpdatedState(onMove)
    val live = if (active) room.recordLive else room.onRecordMuted
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(room.record)
            .semantics { contentDescription = "Equalizer curve with ${bands.size} bands" }
            .testTag("eq_pro_graph")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    fun at(b: PeqBand) =
                        Offset(xOf(b.freqHz) * size.width, size.height * (0.5f - shownGain(b) / (2 * GRAPH_DB)))
                    val hit = latest.indices.minByOrNull { (at(latest[it]) - down.position).getDistance() }
                        ?.takeIf { (at(latest[it]) - down.position).getDistance() < 28.dp.toPx() }
                        ?: return@awaitEachGesture // empty space still scrolls the page
                    down.consume()
                    select(hit)
                    // The point keeps its distance from the finger, so touching it doesn't move it.
                    val grab = at(latest[hit]) - down.position
                    var moved = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        if (!change.positionChanged()) continue
                        change.consume()
                        moved = moved || (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                        if (!moved) continue
                        val p = change.position + grab
                        val gain = (0.5f - p.y / size.height) * 2 * GRAPH_DB
                        move(hit, hzOf(p.x / size.width), tenth(gain.coerceIn(-Parametric.MAX_DB, Parametric.MAX_DB)))
                    }
                }
            },
    ) {
        val grid = room.onRecord.copy(alpha = 0.12f)
        val small = RoomType.micro.copy(color = room.onRecordMuted)
        for (f in listOf(100f, 1_000f, 10_000f)) {
            val x = xOf(f) * size.width
            drawLine(grid, Offset(x, 0f), Offset(x, size.height))
            val label = measurer.measure(if (f < 1000f) "100" else "${(f / 1000).roundToInt()}k", small)
            drawText(label, topLeft = Offset(x + 4.dp.toPx(), size.height - label.size.height - 2.dp.toPx()))
        }
        for (d in listOf(12, 6, 0, -6, -12)) {
            val y = yOf(d.toFloat())
            drawLine(if (d == 0) grid.copy(alpha = 0.3f) else grid, Offset(0f, y), Offset(size.width, y))
            val label = measurer.measure(if (d > 0) "+$d" else "$d".replace('-', '−'), small)
            drawText(label, topLeft = Offset(4.dp.toPx(), y - label.size.height))
        }
        curves.forEachIndexed { i, curve ->
            if (bands[i].active) {
                drawPath(path(curve), room.onRecord.copy(alpha = if (i == selected) 0.7f else 0.25f), style = Stroke(1.dp.toPx()))
            }
        }
        val total = path(sum)
        val area = Path().apply {
            addPath(total)
            lineTo(size.width, yOf(0f))
            lineTo(0f, yOf(0f))
            close()
        }
        drawPath(area, live.copy(alpha = 0.14f))
        drawPath(total, live, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        bands.forEachIndexed { i, b ->
            val center = Offset(xOf(b.freqHz) * size.width, yOf(shownGain(b)))
            val r = 11.dp.toPx()
            drawCircle(if (i == selected) room.amber else room.record, r, center)
            drawCircle(if (b.on) room.amber else room.onRecordMuted, r, center, style = Stroke(1.5.dp.toPx()))
            val n = measurer.measure("${i + 1}", RoomType.micro.copy(color = if (i == selected) room.record else room.onRecord))
            drawText(n, topLeft = center - Offset(n.size.width / 2f, n.size.height / 2f))
        }
    }
}
