package com.harmony.desktop.ui

import androidx.compose.ui.graphics.Color
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.engine.AudioEngine
import com.harmony.desktop.engine.EqConfig
import com.harmony.desktop.engine.PeqBand
import com.harmony.desktop.engine.PeqType
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.NowPlaying
import java.util.Locale

/** Sound studio's starting points for the parametric equalizer (Figma "Parametric EQ", presets). */
object SoundPresets {
    private fun b(t: PeqType, f: Float, g: Float, q: Float = 1f) = PeqBand(t, f, g, q)
    private val LS = PeqType.LOW_SHELF
    private val PK = PeqType.PEAK
    private val HS = PeqType.HIGH_SHELF

    val all: Map<String, Pair<List<PeqBand>, Float>> = linkedMapOf(
        "Flat" to (emptyList<PeqBand>() to 0f),
        "Late night" to (listOf(b(LS, 90f, -3f, 0.7f), b(PK, 250f, -1.5f), b(PK, 1_200f, 1f), b(PK, 3_200f, 1.5f, 1.2f), b(PK, 6_500f, -1.5f, 2f), b(HS, 10_000f, -2.5f, 0.7f)) to -1f),
        "Warm" to (listOf(b(LS, 120f, 2.5f, 0.7f), b(PK, 400f, 1f), b(PK, 3_000f, -1f), b(HS, 9_000f, -2f, 0.7f)) to -2.5f),
        "Bright" to (listOf(b(LS, 100f, -1f, 0.7f), b(PK, 2_500f, 1.5f), b(HS, 8_000f, 3f, 0.7f)) to -3f),
        "Vocal" to (listOf(b(LS, 100f, -2f, 0.7f), b(PK, 1_000f, 1.5f), b(PK, 3_000f, 2.5f, 1.2f), b(HS, 10_000f, 0.5f, 0.7f)) to -2.5f),
        "Bass boost" to (listOf(b(LS, 80f, 5f, 0.7f), b(PK, 200f, 1.5f), b(HS, 12_000f, 1f, 0.7f)) to -5f),
    )
    val names: List<String> get() = all.keys.toList()

    fun apply(app: DesktopApp, name: String) {
        val (bands, preamp) = all[name] ?: return
        val eq = app.settingsFlow.value.eq
        app.setEq(eq.copy(enabled = true, peq = bands, peqOn = bands.isNotEmpty(), peqPreampDb = preamp))
        app.user.setPref("peqPreset", name)
    }
}

/** What the signal path says of the sound, with the colour of its light (Figma "Quality light"). */
enum class SignalQuality(val label: String) {
    LOSSLESS("Lossless"), ENHANCED("Enhanced"), HIGH("High quality"), LOW("Low quality");

    fun color(c: HarmonyColors): Color = when (this) {
        LOSSLESS -> c.lossless
        ENHANCED -> c.enhanced
        HIGH -> c.high
        LOW -> c.low
    }

    fun soft(c: HarmonyColors): Color = when (this) {
        LOSSLESS -> c.selected
        ENHANCED -> c.enhancedSoft
        HIGH -> c.high.copy(alpha = 0.14f)
        LOW -> c.low.copy(alpha = 0.14f)
    }
}

/** Whether Sound studio changes anything now: an on stage that isn't neutral. */
fun EqConfig.shapes(): Boolean = leveling || (enabled && (
    (peqOn && peq.any { it.on && it.gainDb != 0f }) || peqPreampDb != 0f && peqOn ||
        winampGainsDb.any { it != 0f } || winampPreampDb != 0f || clarity || bassDb != 0f || trebleDb != 0f ||
        width != 1f || headroomDb != 0f || crossfeed > 0
    ))

/** The library song playing here, if it is one. */
fun DesktopApp.currentTrack(np: NowPlaying?): LocalTrack? {
    if (np == null || np.fromPhone != null) return null
    val q = player.queue.value
    return q.getOrNull(player.index.value)?.takeIf { it.title == np.title } ?: q.firstOrNull { it.path == np.key }
}

/**
 * How what is heard compares with the file. With the [engine] given, a lossless
 * file counts as heard losslessly only if it reaches the sound card unchanged:
 * same rate, no fewer bits, no shaping and full volume.
 */
fun signalQuality(track: LocalTrack?, np: NowPlaying?, eq: EqConfig, engine: AudioEngine? = null): SignalQuality {
    if (eq.shapes()) return SignalQuality.ENHANCED
    val lossless = track?.lossless ?: (np?.quality?.contains('/') == true)
    if (lossless) return if (engine == null || reachesCardWhole(track, np, engine)) SignalQuality.LOSSLESS else SignalQuality.HIGH
    val kbps = track?.bitrateKbps ?: np?.quality?.substringAfterLast(' ')?.toIntOrNull()
    return if (kbps != null && kbps < 200) SignalQuality.LOW else SignalQuality.HIGH
}

private fun khz(rate: Int): String {
    val k = rate / 1000.0
    return if (k % 1.0 == 0.0) k.toInt().toString() else String.format(Locale.ROOT, "%.1f", k)
}

/** "24 / 96", "16 / 44.1", "320 kbps": the format beside the light. */
fun formatShort(track: LocalTrack?, np: NowPlaying?): String {
    if (track != null) {
        if (track.lossless && track.bitDepth != null && track.sampleRate != null) return "${track.bitDepth} / ${khz(track.sampleRate)}"
        if (track.bitrateKbps != null) return "${track.bitrateKbps} kbps"
        return track.codec?.uppercase() ?: ""
    }
    val q = np?.quality ?: return ""
    val tail = q.substringAfter(' ', "")
    return if (tail.contains('/')) tail.replace("/", " / ") else if (tail.isNotBlank()) "$tail kbps" else q
}

/** "FLAC · 16-bit · 44.1 kHz · stereo". */
fun formatLong(track: LocalTrack?, np: NowPlaying?): String {
    if (track == null) return np?.quality ?: "Unknown format"
    val parts = mutableListOf(track.codec?.uppercase()?.let { if (it.startsWith("PCM")) "WAV" else it } ?: "Audio")
    track.bitDepth?.let { parts += "$it-bit" }
    track.sampleRate?.let { parts += "${khz(it)} kHz" }
    if (!track.lossless) track.bitrateKbps?.let { parts += "$it kbps" }
    parts += "stereo"
    return parts.joinToString(" · ")
}

fun sampleRateLabel(rate: Int?): String = rate?.let { khz(it) + " kHz" } ?: "—"

/** What a sound device is called without the driver in brackets: "Speakers (Realtek(R) Audio)" → "Speakers". */
internal fun shortOutput(name: String?): String = name?.substringBefore(" (")?.trim()?.ifBlank { name } ?: "This computer"

/** The file's own rate: from the library, or from the phone's "FLAC 24/44.1". */
fun sourceRate(track: LocalTrack?, np: NowPlaying?): Int? =
    track?.sampleRate ?: np?.quality?.substringAfter(' ', "")?.substringAfter('/', "")?.toDoubleOrNull()?.let { (it * 1000).toInt() }

/** The file's own bit depth, the same way. */
fun sourceBits(track: LocalTrack?, np: NowPlaying?): Int? =
    track?.bitDepth ?: np?.quality?.substringAfter(' ', "")?.substringBefore('/', "")?.toIntOrNull()

/** True when the file reaches the sound card exactly as it is. */
fun reachesCardWhole(track: LocalTrack?, np: NowPlaying?, engine: AudioEngine): Boolean {
    val rate = sourceRate(track, np) ?: return false
    val bits = engine.outputBits ?: return false
    return rate == engine.sampleRate && bits >= (sourceBits(track, np) ?: 16) && engine.untouched
}

/** "24-bit · 44.1 kHz": what the sound card is fed. */
fun outputLabel(engine: AudioEngine): String = "${engine.outputBits ?: 24}-bit · ${sampleRateLabel(engine.sampleRate)}"
