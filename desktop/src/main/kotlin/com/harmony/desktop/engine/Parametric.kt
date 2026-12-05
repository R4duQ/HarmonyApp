package com.harmony.desktop.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One band of the parametric equalizer (Sound studio, "Parametric EQ"). */
data class PeqBand(
    val type: PeqType = PeqType.PEAK,
    val freqHz: Float = 1_000f,
    val gainDb: Float = 0f,
    val q: Float = 1f,
    val on: Boolean = true,
)

enum class PeqType(val label: String) { LOW_SHELF("Low shelf"), PEAK("Peak"), HIGH_SHELF("High shelf") }

/**
 * The parametric equalizer's filters (RBJ cookbook biquads), its curve for
 * the graph, and the crossfeed for headphones. All gains in dB.
 */
object Parametric {
    const val MAX_BANDS = 10
    const val MAX_DB = 12f

    /** b0, b1, b2, a1, a2 (a0 = 1). */
    fun coefficients(band: PeqBand, sampleRate: Int): DoubleArray {
        val f = band.freqHz.toDouble().coerceIn(10.0, sampleRate * 0.45)
        val a = 10.0.pow(band.gainDb.coerceIn(-MAX_DB, MAX_DB) / 40.0)
        val w0 = 2 * PI * f / sampleRate
        val cw = cos(w0)
        val alpha = sin(w0) / (2 * band.q.toDouble().coerceIn(0.1, 10.0))
        val b0: Double; val b1: Double; val b2: Double; val a0: Double; val a1: Double; val a2: Double
        when (band.type) {
            PeqType.PEAK -> {
                b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a
                a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a
            }
            PeqType.LOW_SHELF -> {
                val sa = 2 * sqrt(a) * alpha
                b0 = a * ((a + 1) - (a - 1) * cw + sa); b1 = 2 * a * ((a - 1) - (a + 1) * cw); b2 = a * ((a + 1) - (a - 1) * cw - sa)
                a0 = (a + 1) + (a - 1) * cw + sa; a1 = -2 * ((a - 1) + (a + 1) * cw); a2 = (a + 1) + (a - 1) * cw - sa
            }
            PeqType.HIGH_SHELF -> {
                val sa = 2 * sqrt(a) * alpha
                b0 = a * ((a + 1) + (a - 1) * cw + sa); b1 = -2 * a * ((a - 1) + (a + 1) * cw); b2 = a * ((a + 1) + (a - 1) * cw - sa)
                a0 = (a + 1) - (a - 1) * cw + sa; a1 = 2 * ((a - 1) - (a + 1) * cw); a2 = (a + 1) - (a - 1) * cw - sa
            }
        }
        return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /** The bands' summed response at [hz], without the preamp. */
    fun responseDb(bands: List<PeqBand>, hz: Double, sampleRate: Int = 48_000): Float {
        var db = 0.0
        for (b in bands) if (b.on && b.gainDb != 0f) db += magnitudeDb(coefficients(b, sampleRate), hz, sampleRate)
        return db.toFloat()
    }

    /** The highest point of the curve, for "Peak after preamp". */
    fun peakDb(bands: List<PeqBand>): Float {
        var peak = -100f
        var hz = 20.0
        while (hz <= 20_000.0) {
            peak = maxOf(peak, responseDb(bands, hz))
            hz *= 1.05
        }
        return peak
    }

    private fun magnitudeDb(c: DoubleArray, hz: Double, sampleRate: Int): Double {
        val w = 2 * PI * hz / sampleRate
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = c[0] + c[1] * c1 + c[2] * c2
        val ni = -(c[1] * s1 + c[2] * s2)
        val dr = 1 + c[3] * c1 + c[4] * c2
        val di = -(c[3] * s1 + c[4] * s2)
        return 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di))
    }
}

/** The parametric bands on both channels, then the crossfeed. Called on the audio thread. */
internal class ParametricStage(private val sampleRate: Int) {
    @Volatile private var coeffs: Array<DoubleArray> = emptyArray()
    private val state = Array(2) { Array(Parametric.MAX_BANDS) { DoubleArray(4) } }
    @Volatile var gain = 1f
        private set

    /** 0 off, 1 light, 2 medium, 3 strong. */
    @Volatile var crossfeed = 0
    private var cfLowL = 0.0
    private var cfLowR = 0.0

    fun set(bands: List<PeqBand>, on: Boolean, preampDb: Float, headroomDb: Float) {
        val active = if (on) bands.filter { it.on && it.gainDb != 0f }.take(Parametric.MAX_BANDS) else emptyList()
        coeffs = Array(active.size) { Parametric.coefficients(active[it], sampleRate) }
        gain = 10f.pow(((if (on) preampDb else 0f) + headroomDb) / 20f)
    }

    val idle: Boolean get() = coeffs.isEmpty() && gain == 1f && crossfeed == 0

    fun process(lr: FloatArray) {
        val cs = coeffs
        for (ch in 0 until 2) {
            var x = (lr[ch] * gain).toDouble()
            for (i in cs.indices) {
                val c = cs[i]
                val z = state[ch][i]
                val y = c[0] * x + c[1] * z[0] + c[2] * z[1] - c[3] * z[2] - c[4] * z[3]
                z[1] = z[0]; z[0] = x; z[3] = z[2]; z[2] = y
                x = y
            }
            lr[ch] = x.toFloat()
        }
        val level = crossfeed
        if (level > 0) {
            // A little of each side, low-passed (~700 Hz), reaches the other ear, as from speakers.
            val mix = when (level) { 1 -> 0.18; 2 -> 0.28; else -> 0.4 }
            val k = 1 - kotlin.math.exp(-2 * PI * 700.0 / sampleRate)
            cfLowL += (lr[0] - cfLowL) * k
            cfLowR += (lr[1] - cfLowR) * k
            val l = lr[0] + mix * cfLowR
            val r = lr[1] + mix * cfLowL
            val norm = 1 / (1 + mix)
            lr[0] = (l * norm).toFloat()
            lr[1] = (r * norm).toFloat()
        }
    }
}
