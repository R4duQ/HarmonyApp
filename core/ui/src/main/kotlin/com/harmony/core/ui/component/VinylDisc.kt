package com.harmony.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * A vinyl record seen from above: a black pressing with fine grooves and the
 * gaps between tracks, the song's artwork as the printed label, and the
 * spindle hole punched through in the field colour.
 *
 * [spin] goes on the part that turns (grooves and label). The sheen is drawn
 * over it without turning, the way light from a lamp stays put on a record
 * that is playing, which is what makes the spin readable.
 */
@Composable
fun VinylDisc(
    artworkUri: String?,
    palette: EditorialPalette,
    modifier: Modifier = Modifier,
    spin: Modifier = Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        // Rotating layer: grooves, label artwork, label ring, and spindle hole.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(spin)
                .drawWithCache {
                    val r = size.minDimension / 2f
                    val c = Offset(size.width / 2f, size.height / 2f)

                    val vinylBrush = Brush.radialGradient(
                        colors = VinylGradientColors,
                        center = c,
                        radius = r.coerceAtLeast(1f),
                    )
                    val grooveStroke = Stroke(width = r * 0.009f)
                    val gapStroke = Stroke(width = r * 0.022f)
                    val leadInStroke = Stroke(width = r * 0.018f)
                    val grooveRadii = FloatArray(GROOVE_COUNT) { i ->
                        val t = i / (GROOVE_COUNT - 1f)
                        r * (0.50f + 0.46f * t)
                    }
                    val gapRadii = FloatArray(TRACK_GAPS.size) { i -> r * TRACK_GAPS[i] }
                    val leadInRadius = r * 0.985f

                    onDrawBehind {
                        drawCircle(brush = vinylBrush, radius = r, center = c)
                        for (i in grooveRadii.indices) {
                            drawCircle(
                                color = if (i % 2 == 0) GrooveEvenColor else GrooveOddColor,
                                radius = grooveRadii[i],
                                center = c,
                                style = grooveStroke,
                            )
                        }
                        for (gapRadius in gapRadii) {
                            drawCircle(
                                color = GapColor,
                                radius = gapRadius,
                                center = c,
                                style = gapStroke,
                            )
                        }
                        drawCircle(
                            color = LeadInColor,
                            radius = leadInRadius,
                            center = c,
                            style = leadInStroke,
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (artworkUri != null) {
                Artwork(
                    artworkUri = artworkUri,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize(LABEL_FRACTION)
                        .clip(CircleShape),
                    cornerRadius = 0.dp,
                )
            } else {
                Box(
                    Modifier
                        .fillMaxSize(LABEL_FRACTION)
                        .clip(CircleShape)
                        .background(palette.accent.copy(alpha = 0.55f)),
                )
            }

            // Thin dark ring where the label meets the vinyl.
            Box(
                Modifier
                    .fillMaxSize(LABEL_FRACTION)
                    .drawWithCache {
                        val ringStroke = Stroke(width = size.minDimension * 0.035f)
                        onDrawBehind {
                            drawCircle(color = LabelRingColor, style = ringStroke)
                        }
                    },
            )

            // Spindle hole.
            Box(
                Modifier
                    .fillMaxSize(HOLE_FRACTION)
                    .clip(CircleShape)
                    .background(palette.field),
            )
        }

        // Static sheen: two opposite glints across the grooves, fixed in place.
        Box(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val r = size.minDimension / 2f
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val sheenBrush = Brush.sweepGradient(
                        0.00f to Color.Transparent,
                        0.09f to SheenBrightColor,
                        0.18f to Color.Transparent,
                        0.50f to Color.Transparent,
                        0.59f to SheenSoftColor,
                        0.68f to Color.Transparent,
                        1.00f to Color.Transparent,
                        center = c,
                    )
                    val sheenRadius = r * (1f + LABEL_FRACTION) / 2f
                    val sheenStroke = Stroke(width = r * (1f - LABEL_FRACTION))

                    onDrawBehind {
                        drawCircle(
                            brush = sheenBrush,
                            radius = sheenRadius,
                            center = c,
                            style = sheenStroke,
                        )
                    }
                },
        )
    }
}

private const val LABEL_FRACTION = 0.46f
private const val HOLE_FRACTION = 0.045f
private const val GROOVE_COUNT = 26
private val TRACK_GAPS = floatArrayOf(0.63f, 0.77f, 0.89f)

private val VinylCore = Color(0xFF1C1A22)
private val VinylRim = Color(0xFF0D0C11)
private val VinylGradientColors = listOf(VinylCore, VinylRim)
private val GrooveEvenColor = Color.White.copy(alpha = 0.075f)
private val GrooveOddColor = Color.White.copy(alpha = 0.045f)
private val GapColor = Color.Black.copy(alpha = 0.55f)
private val LeadInColor = Color.White.copy(alpha = 0.14f)
private val LabelRingColor = Color.Black.copy(alpha = 0.35f)
private val SheenBrightColor = Color.White.copy(alpha = 0.16f)
private val SheenSoftColor = Color.White.copy(alpha = 0.10f)
