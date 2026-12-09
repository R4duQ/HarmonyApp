package com.harmony.feature.downloads

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** The repository root, from a module's test working directory. */
internal val repoRoot: File get() = File(System.getProperty("user.dir"), "../..").canonicalFile

/** Figma's PNG exports for the download redesign (design/figma/downloads). */
internal fun figmaPng(name: String): Bitmap = BitmapFactory.decodeFile(File(repoRoot, "design/figma/downloads/$name").path)

/**
 * How far a Compose render is from a Figma export.
 *
 * [raw] is the mean, over every pixel, of the largest channel difference
 * (0–255). Figma and Skia draw glyph edges differently, so text-dense views
 * never reach 0 even when every box is in place.
 *
 * [smooth] is the same over 3 × 3 averages: glyph edge noise mostly cancels
 * out, while a box that moved, grew or wrapped still shows. A layout mistake
 * of a few dp drives it up several times over.
 */
internal data class FigmaDelta(val raw: Double, val smooth: Double) {
    override fun toString() = String.format(Locale.US, "raw %.2f, smooth %.2f", raw, smooth)
}

/**
 * Compares [height] rows of [actual] from [actualTop] with [figma] from
 * [figmaTop], 393 wide, and writes build/shots/<dir>/<name>-figma-vs-compose-diff.png
 * (Figma | Compose | difference ×4) and <name>.txt.
 */
internal fun compareWithFigma(
    figma: Bitmap,
    figmaTop: Int,
    actual: Bitmap,
    actualTop: Int,
    height: Int,
    dir: String,
    name: String,
    width: Int = 393,
): FigmaDelta {
    val a = IntArray(width * height)
    val b = IntArray(width * height)
    figma.getPixels(a, 0, width, 0, figmaTop, width, height)
    actual.getPixels(b, 0, width, 0, actualTop, width, height)

    fun delta(p: Int, q: Int) = maxOf(
        abs((p shr 16 and 255) - (q shr 16 and 255)),
        abs((p shr 8 and 255) - (q shr 8 and 255)),
        abs((p and 255) - (q and 255)),
    )

    val diff = Bitmap.createBitmap(width * 3, height, Bitmap.Config.ARGB_8888)
    var sum = 0.0
    for (y in 0 until height) for (x in 0 until width) {
        val i = y * width + x
        val d = delta(a[i], b[i])
        sum += d
        diff.setPixel(x, y, a[i])
        diff.setPixel(x + width, y, b[i])
        val v = (d * 4).coerceAtMost(255)
        diff.setPixel(x + width * 2, y, (0xFF shl 24) or (v shl 16) or (v shl 8) or v)
    }

    fun block(px: IntArray, bx: Int, by: Int, shift: Int): Double {
        var s = 0
        for (y in by * 3 until by * 3 + 3) for (x in bx * 3 until bx * 3 + 3) s += px[y * width + x] shr shift and 255
        return s / 9.0
    }
    var smoothSum = 0.0
    val bw = width / 3
    val bh = height / 3
    for (by in 0 until bh) for (bx in 0 until bw) {
        smoothSum += maxOf(
            abs(block(a, bx, by, 16) - block(b, bx, by, 16)),
            abs(block(a, bx, by, 8) - block(b, bx, by, 8)),
            abs(block(a, bx, by, 0) - block(b, bx, by, 0)),
        )
    }

    val result = FigmaDelta(sum / (width * height), smoothSum / (bw * bh))
    val out = File(repoRoot, "build/shots/$dir").apply { mkdirs() }
    File(out, "$name-figma-vs-compose-diff.png").outputStream().use { diff.compress(Bitmap.CompressFormat.PNG, 100, it) }
    File(out, "$name.txt").writeText("$name: $result\n")
    println("$name: $result")
    return result
}
