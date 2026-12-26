package com.harmony.core.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** One band of the parametric equalizer, the same on the phone and on Windows. */
data class PeqBand(
    val type: PeqType = PeqType.PEAK,
    val freqHz: Float = 1_000f,
    val gainDb: Float = 0f,
    val q: Float = 1f,
    val on: Boolean = true,
) {
    /** Whether the band changes the sound at all. */
    val active: Boolean get() = on && (gainDb != 0f || !type.hasGain)

    fun safe() = copy(
        freqHz = (if (freqHz.isFinite()) freqHz else 1_000f).coerceIn(20f, 20_000f),
        gainDb = (if (gainDb.isFinite()) gainDb else 0f).coerceIn(-Parametric.MAX_DB, Parametric.MAX_DB),
        q = (if (q.isFinite()) q else 1f).coerceIn(Parametric.MIN_Q, Parametric.MAX_Q),
    )
}

/** Names are saved in settings: don't rename them. */
enum class PeqType(val label: String, val hasGain: Boolean = true) {
    LOW_SHELF("Low shelf"), PEAK("Peak"), HIGH_SHELF("High shelf"),
    HIGH_PASS("High pass", hasGain = false), LOW_PASS("Low pass", hasGain = false),
}

/** The parametric equalizer's filters (RBJ cookbook biquads) and its curve for the graph. All gains in dB. */
object Parametric {
    const val MAX_BANDS = 10
    const val MAX_DB = 12f
    const val MIN_Q = 0.1f
    const val MAX_Q = 12f

    /** b0, b1, b2, a1, a2 (a0 = 1). */
    fun coefficients(band: PeqBand, sampleRate: Int): DoubleArray {
        val f = band.freqHz.toDouble().coerceIn(10.0, sampleRate * 0.45)
        val a = 10.0.pow(band.gainDb.coerceIn(-MAX_DB, MAX_DB) / 40.0)
        val w0 = 2 * PI * f / sampleRate
        val cw = cos(w0)
        val alpha = sin(w0) / (2 * band.q.coerceIn(MIN_Q, MAX_Q).toDouble())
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
            PeqType.HIGH_PASS -> {
                b0 = (1 + cw) / 2; b1 = -(1 + cw); b2 = (1 + cw) / 2
                a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha
            }
            PeqType.LOW_PASS -> {
                b0 = (1 - cw) / 2; b1 = 1 - cw; b2 = (1 - cw) / 2
                a0 = 1 + alpha; a1 = -2 * cw; a2 = 1 - alpha
            }
        }
        return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /** One band's response at each of [hz]. */
    fun curveDb(band: PeqBand, hz: DoubleArray, sampleRate: Int = 48_000): FloatArray {
        if (!band.active) return FloatArray(hz.size)
        val c = coefficients(band, sampleRate)
        return FloatArray(hz.size) { magnitudeDb(c, hz[it], sampleRate).toFloat() }
    }

    /** The bands' summed response at each of [hz], without the preamp. */
    fun curveDb(bands: List<PeqBand>, hz: DoubleArray, sampleRate: Int = 48_000): FloatArray {
        val sum = FloatArray(hz.size)
        for (b in bands) curveDb(b, hz, sampleRate).forEachIndexed { i, db -> sum[i] += db }
        return sum
    }

    /** The bands' summed response at [hz], without the preamp. */
    fun responseDb(bands: List<PeqBand>, hz: Double, sampleRate: Int = 48_000): Float =
        curveDb(bands, doubleArrayOf(hz), sampleRate)[0]

    /** [count] frequencies from 20 Hz to 20 kHz, evenly spaced on a log axis. */
    fun logGrid(count: Int) = DoubleArray(count) { 20.0 * 1000.0.pow(it / (count - 1.0)) }

    /** The highest point of the curve; each band's own centre counts too, so a narrow peak isn't stepped over. */
    fun peakDb(bands: List<PeqBand>): Float =
        curveDb(bands, SCAN + bands.map { it.freqHz.toDouble() }).max()

    private val SCAN = logGrid(145)

    private fun magnitudeDb(c: DoubleArray, hz: Double, sampleRate: Int): Double {
        val w = 2 * PI * hz / sampleRate
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = c[0] + c[1] * c1 + c[2] * c2
        val ni = -(c[1] * s1 + c[2] * s2)
        val dr = 1 + c[3] * c1 + c[4] * c2
        val di = -(c[3] * s1 + c[4] * s2)
        // The floor keeps a high-pass finite where it reaches silence.
        return 10 * log10(((nr * nr + ni * ni) / (dr * dr + di * di)).coerceAtLeast(1e-12))
    }
}

/** The phone's Pro equalizer: free bands that take the place of the ten sliders. */
data class ProEq(
    val on: Boolean = false,
    val bands: List<PeqBand> = emptyList(),
    /** Lower the level by the curve's highest point, so a boost can't clip. */
    val autoPreamp: Boolean = true,
    /** Used when [autoPreamp] is off. */
    val preampDb: Float = 0f,
) {
    val effectivePreampDb: Float
        get() = if (autoPreamp) -Parametric.peakDb(bands).coerceAtLeast(0f) else preampDb

    fun safe() = copy(
        bands = bands.take(Parametric.MAX_BANDS).map { it.safe() },
        preampDb = (if (preampDb.isFinite()) preampDb else 0f).coerceIn(-MAX_CUT_DB, 0f),
    )

    fun encode(): String = (listOf("$on,$autoPreamp,$preampDb") +
        bands.map { "${it.type.name},${it.freqHz},${it.gainDb},${it.q},${it.on}" }).joinToString("|")

    companion object {
        const val MAX_CUT_DB = 24f

        /** What [encode] wrote; a band that can't be read is left out. */
        fun decode(raw: String?): ProEq {
            val parts = raw?.split('|') ?: return ProEq()
            val head = parts[0].split(',')
            if (head.size != 3) return ProEq()
            return ProEq(
                on = head[0].toBoolean(),
                autoPreamp = head[1].toBoolean(),
                preampDb = head[2].toFloatOrNull() ?: 0f,
                bands = parts.drop(1).mapNotNull { p ->
                    val f = p.split(',')
                    val type = PeqType.entries.firstOrNull { it.name == f[0] }
                    if (type == null || f.size != 5) return@mapNotNull null
                    PeqBand(
                        type,
                        f[1].toFloatOrNull() ?: return@mapNotNull null,
                        f[2].toFloatOrNull() ?: return@mapNotNull null,
                        f[3].toFloatOrNull() ?: return@mapNotNull null,
                        f[4].toBoolean(),
                    )
                },
            ).safe()
        }
    }
}
