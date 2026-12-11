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
    private class Config(
        val coeffs: Array<DoubleArray>,
        val signature: List<Pair<Int, PeqType>>,
        val enabled: Boolean,
        val targetGain: Float,
    )

    @Volatile private var config = Config(emptyArray(), emptyList(), enabled = false, targetGain = 1f)
    private var activeCoeffs: Array<DoubleArray> = emptyArray()
    private var lastSignature: List<Pair<Int, PeqType>> = emptyList()
    private val state = Array(2) { Array(Parametric.MAX_BANDS) { DoubleArray(4) } }
    @Volatile var gain = 1f
        private set
    private var curGain = 1f
    private var curWet = 0f

    /** 0 off, 1 light, 2 medium, 3 strong. */
    @Volatile var crossfeed = 0
    private val cfK = 1.0 - kotlin.math.exp(-2.0 * PI * 700.0 / sampleRate)
    private var curCfMix = 0.0
    private var cfLowL = 0.0
    private var cfLowR = 0.0

    fun set(bands: List<PeqBand>, on: Boolean, preampDb: Float, headroomDb: Float) {
        val indexed = if (on) {
            bands.mapIndexedNotNull { idx, b -> if (b.on && b.gainDb != 0f) idx to b else null }
                .take(Parametric.MAX_BANDS)
        } else {
            emptyList()
        }
        val newCoeffs = Array(indexed.size) { Parametric.coefficients(indexed[it].second, sampleRate) }
        val newSig = indexed.map { (idx, b) -> idx to b.type }
        val newGain = 10f.pow(((if (on) preampDb else 0f) + headroomDb) / 20f)
        gain = newGain
        config = Config(newCoeffs, newSig, enabled = indexed.isNotEmpty(), targetGain = newGain)
    }

    val idle: Boolean get() = idle(true)

    fun idle(active: Boolean): Boolean {
        val cfg = config
        val targetGain = if (active) cfg.targetGain else 1f
        val targetWet = if (active && cfg.enabled) 1f else 0f
        val targetCf = if (active) crossfeed else 0
        return targetWet == 0f && curWet == 0f &&
            targetGain == 1f && curGain == 1f &&
            targetCf == 0 && curCfMix == 0.0
    }

    fun process(lr: FloatArray) = process(lr, active = true)

    fun process(lr: FloatArray, active: Boolean) {
        val cfg = config
        if (cfg.enabled) {
            if (cfg.signature != lastSignature) {
                for (ch in 0 until 2) {
                    for (i in 0 until Parametric.MAX_BANDS) state[ch][i].fill(0.0)
                }
                lastSignature = cfg.signature
            }
            activeCoeffs = cfg.coeffs
        }

        val targetGain = if (active) cfg.targetGain else 1f
        curGain += (targetGain - curGain) * EASE
        if (kotlin.math.abs(targetGain - curGain) < 1e-5f) curGain = targetGain

        val targetWet = if (active && cfg.enabled) 1f else 0f
        curWet += (targetWet - curWet) * EASE
        if (kotlin.math.abs(targetWet - curWet) < 1e-5f) curWet = targetWet

        val cs = activeCoeffs
        if (curWet > 0f && cs.isNotEmpty()) {
            val wet = curWet
            val dry = 1f - wet
            for (ch in 0 until 2) {
                val drySample = lr[ch] * curGain
                var x = drySample.toDouble()
                for (i in cs.indices) {
                    val c = cs[i]
                    val z = state[ch][i]
                    val y = c[0] * x + c[1] * z[0] + c[2] * z[1] - c[3] * z[2] - c[4] * z[3]
                    z[1] = z[0]; z[0] = x
                    z[3] = z[2]; z[2] = if (kotlin.math.abs(y) < 1e-20) 0.0 else y
                    x = y
                }
                lr[ch] = if (wet >= 0.9999f) x.toFloat() else drySample * dry + x.toFloat() * wet
            }
        } else {
            if (curGain != 1f) {
                lr[0] *= curGain
                lr[1] *= curGain
            }
            if (curWet == 0f && !cfg.enabled && activeCoeffs.isNotEmpty()) {
                activeCoeffs = emptyArray()
                lastSignature = emptyList()
                for (ch in 0 until 2) {
                    for (i in 0 until Parametric.MAX_BANDS) state[ch][i].fill(0.0)
                }
            }
        }

        val level = if (active) crossfeed else 0
        val targetCfMix = when (level) {
            0 -> 0.0
            1 -> 0.18
            2 -> 0.28
            else -> 0.4
        }
        curCfMix += (targetCfMix - curCfMix) * EASE
        if (kotlin.math.abs(targetCfMix - curCfMix) < 1e-5) curCfMix = targetCfMix
        if (curCfMix > 0.0) {
            // A little of each side, low-passed (~700 Hz), reaches the other ear, as from speakers.
            cfLowL += (lr[0] - cfLowL) * cfK
            cfLowR += (lr[1] - cfLowR) * cfK
            val l = lr[0] + curCfMix * cfLowR
            val r = lr[1] + curCfMix * cfLowL
            val norm = 1.0 / (1.0 + curCfMix)
            lr[0] = (l * norm).toFloat()
            lr[1] = (r * norm).toFloat()
        } else {
            cfLowL = 0.0
            cfLowR = 0.0
        }
    }

    private companion object {
        const val EASE = 0.002f
    }
}
