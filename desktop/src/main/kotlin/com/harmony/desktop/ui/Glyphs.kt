package com.harmony.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The desktop design's own glyphs, from the Figma file's vectors: the
 * transport's buttons and the title bar's captions. Drawn in black and tinted
 * where they are used.
 */
object Glyphs {
    private fun glyph(name: String, w: Float, h: Float, vararg paths: String, stroke: Float = 0f, fill: Boolean = false): ImageVector =
        ImageVector.Builder(name, w.dp, h.dp, w, h).apply {
            paths.forEach { d ->
                addPath(
                    pathData = addPathNodes(d),
                    fill = if (fill) SolidColor(Color.Black) else null,
                    stroke = if (stroke > 0f) SolidColor(Color.Black) else null,
                    strokeLineWidth = stroke,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    val Repeat = glyph(
        "Repeat", 11.5425f, 12.9675f,
        "M0.78375 2.92125H10.7588M8.62125 0.78375L10.7588 2.92125L8.62125 5.05875M10.7588 10.0462H0.78375M2.92125 12.1837L0.78375 10.0462L2.92125 7.90875",
        stroke = 1.5675f,
    )

    /** Repeat one: the same arrows with a "1" between them. */
    val RepeatOne = glyph(
        "RepeatOne", 11.5425f, 12.9675f,
        "M0.78375 2.92125H10.7588M8.62125 0.78375L10.7588 2.92125L8.62125 5.05875M10.7588 10.0462H0.78375M2.92125 12.1837L0.78375 10.0462L2.92125 7.90875",
        "M5.2 5.6L6.1 5.0V8.0",
        stroke = 1.3f,
    )

    /** Previous: a circular arrow back to the start of the song. */
    val Replay = glyph(
        "Replay", 14.3596f, 14.4571f,
        "M0.779755 6.11127C1.03151 4.67772 1.76206 3.37165 2.84981 2.4055C3.93851 1.43926 5.32265 0.869732 6.7752 0.789552C8.2287 0.709372 9.667 1.12319 10.8555 1.96375C12.043 2.80431 12.9122 4.02212 13.3207 5.41919C13.7292 6.81626 13.6532 8.31042 13.1041 9.65866C12.556 11.007 11.567 12.13 10.2997 12.8451C9.03145 13.5604 7.55991 13.8256 6.12161 13.5978C4.68426 13.3701 3.36565 12.6627 2.38145 11.5907M0.779755 2.14929V6.11127H4.74125",
        stroke = 1.55951f,
    )

    val Play = glyph("Play", 12.1287f, 15.7454f, "M0.639374 0.639375L11.4893 7.87277L0.639374 15.1061V0.639375Z", stroke = 1.27875f, fill = true)

    /** Pause: two rounded bars, the play triangle's height. */
    val Pause = glyph("Pause", 12.1287f, 15.7454f, "M1.6 1.2H4.4V14.5H1.6Z", "M7.7 1.2H10.5V14.5H7.7Z", stroke = 1.27875f, fill = true)

    val Next = glyph(
        "Next", 13.2523f, 13.253f,
        "M12.5266 0.725696V12.5274M0.725695 0.725696L9.99771 6.62653L0.725695 12.5274V0.725696Z",
        stroke = 1.45139f, fill = true,
    )

    val Shuffle = glyph(
        "Shuffle", 15.8175f, 15.8175f,
        "M12.1837 9.33375L15.0337 12.1837L12.1837 15.0337",
        "M12.1837 0.78375L15.0337 3.63375L12.1837 6.48375",
        "M0.78375 12.1838H2.565C2.9621 12.1836 3.35445 12.0885 3.7069 11.9063C4.0603 11.7242 4.36525 11.4602 4.5961 11.1364L5.08061 10.4453",
        "M0.78375 3.63375H2.565C2.9621 3.63384 3.35445 3.72903 3.7069 3.91115C4.0603 4.09336 4.36524 4.35737 4.59514 4.68113L9.7964 11.1364C10.0272 11.4601 10.3322 11.7241 10.6856 11.9064C11.0381 12.0885 11.4304 12.1837 11.8275 12.1838H15.0337",
        "M15.0337 3.63375H11.8274C11.4303 3.63384 11.038 3.72903 10.6846 3.91115C10.3321 4.09336 10.0272 4.35737 9.79631 4.68113L9.27855 5.3865",
        stroke = 1.5675f,
    )

    val Minimize = glyph("Minimize", 16f, 16f, "M3 8C3 7.72386 3.22386 7.5 3.5 7.5H12.5C12.7761 7.5 13 7.72386 13 8C13 8.27614 12.7761 8.5 12.5 8.5H3.5C3.22386 8.5 3 8.27614 3 8Z", fill = true)

    val Maximize = glyph(
        "Maximize", 16f, 16f,
        "M2 4.5C2 3.11929 3.11929 2 4.5 2H11.5C12.8807 2 14 3.11929 14 4.5V11.5C14 12.8807 12.8807 14 11.5 14H4.5C3.11929 14 2 12.8807 2 11.5V4.5ZM4.5 3C3.67157 3 3 3.67157 3 4.5V11.5C3 12.3284 3.67157 13 4.5 13H11.5C12.3284 13 13 12.3284 13 11.5V4.5C13 3.67157 12.3284 3 11.5 3H4.5Z",
        fill = true,
    )

    /** Restore: two overlapping squares, as Windows draws it. */
    val Restore = glyph(
        "Restore", 16f, 16f,
        "M4.5 5.5H10.5C11.0523 5.5 11.5 5.94772 11.5 6.5V12.5C11.5 13.0523 11.0523 13.5 10.5 13.5H4.5C3.94772 13.5 3.5 13.0523 3.5 12.5V6.5C3.5 5.94772 3.94772 5.5 4.5 5.5Z",
        "M5.5 3.5C5.5 2.94772 5.94772 2.5 6.5 2.5H12.5C13.0523 2.5 13.5 2.94772 13.5 3.5V9.5C13.5 10.0523 13.0523 10.5 12.5 10.5",
        stroke = 1f,
    )

    /** Exit full screen: four corners pointing in. */
    val ExitFullScreen = glyph(
        "ExitFullScreen", 16f, 16f,
        "M6 2.5V6H2.5", "M10 2.5V6H13.5", "M6 13.5V10H2.5", "M10 13.5V10H13.5",
        stroke = 1f,
    )

    val Close = glyph(
        "Close", 16f, 16f,
        "M2.58859 2.71569L2.64645 2.64645C2.82001 2.47288 3.08944 2.4536 3.28431 2.58859L3.35355 2.64645L8 7.293L12.6464 2.64645C12.8417 2.45118 13.1583 2.45118 13.3536 2.64645C13.5488 2.84171 13.5488 3.15829 13.3536 3.35355L8.707 8L13.3536 12.6464C13.5271 12.82 13.5464 13.0894 13.4114 13.2843L13.3536 13.3536C13.18 13.5271 12.9106 13.5464 12.7157 13.4114L12.6464 13.3536L8 8.707L3.35355 13.3536C3.15829 13.5488 2.84171 13.5488 2.64645 13.3536C2.45118 13.1583 2.45118 12.8417 2.64645 12.6464L7.293 8L2.64645 3.35355C2.47288 3.17999 2.4536 2.91056 2.58859 2.71569Z",
        fill = true,
    )

    val Search = glyph(
        "Search", 16f, 16f,
        "M11.0195 11.7266C10.0658 12.5217 8.83875 13 7.5 13C4.46243 13 2 10.5376 2 7.5C2 4.46243 4.46243 2 7.5 2C10.5376 2 13 4.46243 13 7.5C13 8.83875 12.5217 10.0658 11.7266 11.0195L14.8535 14.1464C15.0488 14.3417 15.0488 14.6583 14.8535 14.8536C14.6583 15.0488 14.3417 15.0488 14.1464 14.8536L11.0195 11.7266ZM12 7.5C12 5.01472 9.98528 3 7.5 3C5.01472 3 3 5.01472 3 7.5C3 9.98528 5.01472 12 7.5 12C9.98528 12 12 9.98528 12 7.5Z",
        fill = true,
    )
}
