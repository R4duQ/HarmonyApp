package com.harmony.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harmony.desktop.player.Art
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The record's size against the sleeve, its grooves and its label, as drawn in Figma ("Vinyl"). */
private const val RecordScale = 0.9345f
private const val OuterGroove = 0.957f
private const val InnerGroove = 0.35f
private const val LabelScale = 0.198f
private val RecordBlack = Color(0xFF15191A)
private val GrooveOuter = Color(0xFF343C3E)
private val GrooveInner = Color(0xFF252B2D)

/**
 * The sleeve and its record (Figma "Vinyl · Light / Dark"): the cover, with
 * the record half out of it to the right; 24 grooves, a label printed with the
 * cover and the spindle hole. The label turns while [spinning].
 * It is [cover] × (1 + [RecordScale] / 2) wide and [cover] high.
 */
@Composable
fun Vinyl(art: Art?, loader: ImageLoader, cover: Dp, spinning: Boolean, modifier: Modifier = Modifier) {
    val c = LocalHarmonyColors.current
    val record = cover * RecordScale
    val label = record * LabelScale
    val turn = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(spinning) {
        // 33⅓ turns a minute, on the wall clock, so a spinning record never keeps a test's clock busy.
        if (spinning) withContext(Dispatchers.Default) {
            var last = System.nanoTime()
            while (true) {
                delay(33)
                val now = System.nanoTime()
                turn.floatValue = (turn.floatValue + (now - last) / 1e9f * 200f) % 360f
                last = now
            }
        }
    }
    Box(modifier.size(cover + record / 2, cover)) {
        Box(Modifier.offset(x = cover - record / 2, y = (cover - record) / 2).size(record)) {
            Canvas(Modifier.size(record)) {
                val r = size.minDimension / 2
                val centre = Offset(r, r)
                // The soft shadow down and to the right.
                drawIntoCanvas { canvas ->
                    val paint = org.jetbrains.skia.Paint().apply {
                        color = (if (c.dark) Color.Black.copy(alpha = 0.45f) else Color(0x73B8C4CA)).toArgb()
                        maskFilter = org.jetbrains.skia.MaskFilter.makeBlur(org.jetbrains.skia.FilterBlurMode.NORMAL, r * 0.059f)
                        isAntiAlias = true
                    }
                    canvas.nativeCanvas.drawCircle(centre.x + r * 0.05f, centre.y + r * 0.059f, r, paint)
                }
                drawCircle(RecordBlack, r, centre)
                val stroke = Stroke(width = (r * 0.0055f).coerceAtLeast(0.6f))
                for (i in 0 until 24) {
                    val t = i / 23f
                    drawCircle(lerp(GrooveOuter, GrooveInner, t), r * (OuterGroove - (OuterGroove - InnerGroove) * t), centre, style = stroke)
                }
            }
            // The label with the cover printed on it, and the spindle hole.
            Box(Modifier.offset(x = (record - label) / 2, y = (record - label) / 2).size(label).graphicsLayer { rotationZ = turn.floatValue }) {
                ArtImage(art, loader, CircleShape, Modifier.size(label))
            }
            Canvas(Modifier.offset(x = (record - label) / 2, y = (record - label) / 2).size(label)) {
                val r = size.minDimension * 0.054f
                drawCircle(RecordBlack, r, center)
                drawCircle(Color.White.copy(alpha = 0.45f), r * 0.84f, center, style = Stroke(r * 0.32f))
            }
        }
        ArtImage(art, loader, RoundedCornerShape(0.dp), Modifier.size(cover).clip(RoundedCornerShape(1.dp)).background(RecordBlack))
    }
}
