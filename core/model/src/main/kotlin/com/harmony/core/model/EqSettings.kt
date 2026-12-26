package com.harmony.core.model

/**
 * The equalizer, as the native engine (core:eq-engine) runs it: ten bands
 * from 31 Hz to 16 kHz, -12..+12 dB each, a preamp, and Auto.
 *
 * Gains are clamped again by the engine (defense in depth: a corrupt persisted
 * value must not be able to blow out the output stage).
 */
data class EqSettings(
    /** The sliders apply. Off is flat; the engine's protection stages stay on either way. */
    val enabled: Boolean = false,
    /** One gain per [BAND_CENTERS_HZ] band, dB. */
    val bandGainsDb: List<Float> = FLAT,
    /** A preamp on top of the engine's automatic headroom, -12..+12 dB. */
    val preampDb: Float = 0f,
    /**
     * AUTO: live spectral auto-calibration. The engine measures the music's
     * balance as it plays and adds live offsets (±4.5 dB) to [bandGainsDb]:
     * thin sub-bass and air lifted, mud and harshness cut. Never from tags.
     */
    val auto: Boolean = false,
    /**
     * Android 14+ with a USB DAC: hand the DAC the file's PCM untouched instead
     * of equalizing it. Ignored everywhere else.
     */
    val bitPerfectUsb: Boolean = false,
    /**
     * Enables one adaptive stage, either Studio or the original 24-band
     * Classic profile. While enabled it suspends Auto without changing the
     * stored preference. The ten manual bands still follow it.
     */
    val clarity: Boolean = false,
    /** Clarity's intensity, 0..1; 0.5 is the model's default. */
    val clarityIntensity: Float = EqClarity.DEFAULT_INTENSITY,
    /** −1 holds back more of what pushes forward, +1 brings out more of what is covered up. */
    val clarityBalance: Float = 0f,
    val studio: ClarityStudio = ClarityStudio(),
    /** While on, takes the place of the ten bands, their preamp and Auto; their stored values stay. */
    val pro: ProEq = ProEq(),
) {
    val proActive: Boolean get() = enabled && pro.on

    val autoActive: Boolean get() = enabled && auto && !pro.on

    companion object {
        const val BAND_COUNT = 10
        const val MAX_GAIN_DB = 12f
        const val MAX_PREAMP_DB = 12f
        val BAND_CENTERS_HZ = listOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
        val BAND_LABELS = listOf("31", "62", "125", "250", "500", "1K", "2K", "4K", "8K", "16K")
        val FLAT: List<Float> = List(BAND_COUNT) { 0f }

        /** [gains] made safe: ten finite values within ±[MAX_GAIN_DB]. */
        fun sanitize(gains: List<Float>?): List<Float> =
            List(BAND_COUNT) { i ->
                gains?.getOrNull(i)?.takeIf { it.isFinite() }?.coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB) ?: 0f
            }
    }
}

/** Clarity Live's bands and limits, as the engine (native/harmonyeq/src/clarity.rs) has them. */
object EqClarity {
    const val BAND_COUNT = 24
    const val LOW_HZ = 40f
    const val HIGH_HZ = 16_000f
    const val DEFAULT_INTENSITY = 0.5f

    private fun erbNumber(hz: Float): Float = 21.4f * kotlin.math.log10(1f + 0.00437f * hz)
    private fun hzOfErb(erb: Float): Float = (Math.pow(10.0, erb / 21.4).toFloat() - 1f) / 0.00437f

    /** Band centres, Hz: evenly spaced on the ERB scale, narrow in the bass and wide in the treble. */
    val CENTERS_HZ: List<Float> = run {
        val low = erbNumber(LOW_HZ)
        val step = (erbNumber(HIGH_HZ) - low) / BAND_COUNT
        List(BAND_COUNT) { hzOfErb(low + step * (it + 0.5f)) }
    }

    /** "64", "1.2K", "12K": a band's centre for a narrow axis. */
    fun label(band: Int): String {
        val hz = CENTERS_HZ[band]
        return when {
            hz < 1000f -> "${(hz / 10f).toInt() * 10}"
            hz < 10_000f -> "${(hz / 100f).toInt() / 10f}K"
            else -> "${(hz / 1000f).toInt()}K"
        }
    }

    fun intensity(value: Float): Float = value.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: DEFAULT_INTENSITY
    fun balance(value: Float): Float = value.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
}

/** The presets, as Winamp named them (its curves moved onto these bands), and a few more. */
object EqPresets {
    val ALL: List<Pair<String, List<Float>>> = listOf(
        "Flat" to EqSettings.FLAT,
        "Acoustic" to listOf(3f, 3f, 2f, 1f, 1f, 1f, 2f, 3f, 3f, 2f),
        "Bass Boost" to listOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f),
        "Classical" to listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, -2f, -5.5f, -7f),
        "Club" to listOf(0f, 0f, 0f, 4f, 4.5f, 4f, 4f, 3.5f, 1.5f, 0f),
        "Dance" to listOf(7f, 7f, 6f, 3f, 0.5f, 0f, -2.5f, -4.5f, -5.5f, 0f),
        "Full Bass" to listOf(7f, 7f, 6f, 4f, 1.5f, -1f, -3f, -5f, -6f, -6f),
        "Full Bass & Treble" to listOf(5.5f, 5.5f, 4.5f, 1.5f, -4f, -3.5f, -0.5f, 3f, 7f, 9f),
        "Full Treble" to listOf(-7f, -7f, -7f, -7f, -4f, 2f, 6f, 10f, 12f, 12f),
        "Headphones" to listOf(3.5f, 4f, 7f, 5.5f, -0.5f, -2f, 0f, 2f, 5f, 11f),
        "Hip-Hop" to listOf(6f, 5.5f, 3f, 1f, -1f, 0f, 1f, 1.5f, 2f, 2.5f),
        "Jazz" to listOf(3f, 2.5f, 1f, 1.5f, -1f, -1f, 0f, 1.5f, 3f, 3.5f),
        "Large Hall" to listOf(8f, 8f, 8f, 5.5f, 4f, 0f, -2.5f, -3.5f, -3.5f, 0f),
        "Live" to listOf(-3.5f, -3.5f, -1f, 2f, 4f, 4f, 4f, 3.5f, 2.5f, 2f),
        "Party" to listOf(5.5f, 5.5f, 5.5f, 2f, 0f, 0f, 0f, 0f, 0f, 5.5f),
        "Pop" to listOf(-1f, -1f, 2f, 5f, 6f, 4f, 1.5f, -0.5f, -2f, -1f),
        "Reggae" to listOf(0f, 0f, 0f, 0f, -3f, 0f, 3f, 5f, 3f, 0f),
        "Rock" to listOf(6f, 6f, 4.5f, -1.5f, -5.5f, -2.5f, 1f, 4.5f, 7.5f, 8.5f),
        "Ska" to listOf(-2f, -2f, -3f, -3f, -1f, 3f, 4f, 5f, 7f, 7f),
        "Soft" to listOf(3.5f, 3.5f, 2f, 0.5f, -1.5f, 0f, 2f, 4f, 6.5f, 9f),
        "Soft Rock" to listOf(3f, 3f, 3f, 2f, 0.5f, -3f, -4f, -3.5f, -1.5f, 6.5f),
        "Techno" to listOf(6f, 6f, 4.5f, 1.5f, -3f, -3.5f, -1.5f, 2.5f, 6.5f, 6.5f),
        "Treble Boost" to listOf(0f, 0f, 0f, 0f, 0f, 0f, 2f, 4f, 5f, 6f),
        "Vocal" to listOf(-2f, -1f, 0f, 2f, 4f, 4f, 3f, 1f, 0f, -1f),
    )

    fun named(name: String): List<Float>? = ALL.firstOrNull { it.first == name }?.second

    /** The preset [gains] match, if any. */
    fun matching(gains: List<Float>): String? = ALL.firstOrNull { (_, preset) ->
        preset.indices.all { kotlin.math.abs(preset[it] - gains.getOrElse(it) { 0f }) < 0.05f }
    }?.first
}

/** Settings migrations for the equalizer. */
object EqAuto {
    /**
     * Turns the old Winamp equalizer's sliders (60 Hz … 16 kHz, ±20 dB) into
     * these bands, so the sound a listener chose before survives the update.
     */
    fun fromWinampBands(winampDb: List<Float>): List<Float> {
        if (winampDb.size != WINAMP_HZ.size) return EqSettings.FLAT
        return EqSettings.BAND_CENTERS_HZ.map { f ->
            val v = when {
                f <= WINAMP_HZ.first() -> winampDb.first()
                f >= WINAMP_HZ.last() -> winampDb.last()
                else -> {
                    val i = (0 until WINAMP_HZ.size - 1).first { f >= WINAMP_HZ[it] && f <= WINAMP_HZ[it + 1] }
                    val t = (kotlin.math.ln(f / WINAMP_HZ[i]) / kotlin.math.ln(WINAMP_HZ[i + 1] / WINAMP_HZ[i]))
                    winampDb[i] + (winampDb[i + 1] - winampDb[i]) * t
                }
            }
            (kotlin.math.round(v * 2f) / 2f).coerceIn(-EqSettings.MAX_GAIN_DB, EqSettings.MAX_GAIN_DB)
        }
    }

    private val WINAMP_HZ = listOf(60f, 170f, 310f, 600f, 1_000f, 3_000f, 6_000f, 12_000f, 14_000f, 16_000f)
}
