package com.harmony.feature.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harmony.core.model.MoodFilter
import com.harmony.core.model.QueuedDecision
import com.harmony.core.model.ReasonTag
import com.harmony.core.ui.room.FormatTag
import com.harmony.core.ui.theme.RoomType

/** How far one tap of Calmer or Livelier moves the energy the mix aims for. */
internal const val STEER_STEP = 0.2f

/** The energy one step calmer or livelier than [current] (no target yet counts as the middle). */
internal fun steppedEnergy(current: Float?, livelier: Boolean): Float =
    ((current ?: 0.5f) + if (livelier) STEER_STEP else -STEER_STEP).coerceIn(0f, 1f)

/**
 * Steering callbacks wired between Now Playing and the unified Smart Shuffle
 * sheet. Every action maps directly to an existing [PlayerViewModel] call.
 */
internal class SteerCallbacks(
    val energy: Float?,
    val mood: MoodFilter?,
    val onEnergy: (Float) -> Unit = {},
    val onMood: (MoodFilter?) -> Unit = {},
    val onJourney: (MoodFilter) -> Unit = {},
    val onTune: () -> Unit = {},
    val onStartMix: () -> Unit = {},
)

/** The moods offered while steering, in the listener's words (the same as Listen's). */
internal val SteerMoods: List<Pair<MoodFilter, Int>> = listOf(
    MoodFilter.CALM to R.string.steer_mood_calm,
    MoodFilter.FOCUS to R.string.steer_mood_focus,
    MoodFilter.WORKOUT to R.string.steer_mood_energy,
    MoodFilter.HAPPY to R.string.steer_mood_happy,
    MoodFilter.DARK to R.string.steer_mood_late_night,
    MoodFilter.PARTY to R.string.steer_mood_party,
    MoodFilter.RELAXING to R.string.steer_mood_relaxed,
    MoodFilter.SAD to R.string.steer_mood_melancholy,
    MoodFilter.EPIC to R.string.steer_mood_epic,
    MoodFilter.EMOTIONAL to R.string.steer_mood_emotional,
    MoodFilter.AGGRESSIVE to R.string.steer_mood_intense,
)

/** Why Smart Shuffle picked this song, in plain words; null when it did not pick it. */
internal fun pickReason(decision: QueuedDecision?): String? = decision?.let {
    when (it.trace.reason) {
        ReasonTag.VIBE_MATCH -> "Sounds like the last song · ${it.vibeMatchPct}% match"
        ReasonTag.MARKOV_FAVORITE -> "Often follows your last song"
        ReasonTag.BANDIT_GEM -> "One you haven't played in a while"
        ReasonTag.POST_SKIP_PIVOT -> "A change of direction after your skip"
        ReasonTag.PROVEN_FAVORITE -> "One of your favourites"
        ReasonTag.SONIC_ADVENTURE -> "Further from your usual"
        ReasonTag.COLD_START -> "A fresh pick"
    }
}

/**
 * The file's quality as a short tag and in full words: "HI-RES 24/96" read as
 * "Hi-Res lossless, 24-bit, 96 kilohertz". Lossy files say their bitrate.
 */
internal fun formatTagFor(info: MiniPlayerAudioInfo?, bitDepth: Int?): Pair<String, String>? {
    info ?: return null
    info.dolby?.let { codec ->
        // "Dolby Atmos": the version the phone decodes, not the song's FLAC.
        val spoken = listOfNotNull(codec.label, info.channels?.let(::channelLayout)?.let { "$it channels" }).joinToString(", ")
        return codec.label to spoken
    }
    val khz = info.sampleRateHz?.takeIf { it > 0 }?.let { hz ->
        val k = hz / 1000.0
        if (k % 1.0 == 0.0) k.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, k)
    }
    return if (info.isLossless) {
        val hiRes = (bitDepth ?: 16) > 16 || (info.sampleRateHz ?: 0) > 48_000
        val depth = bitDepth?.takeIf { it > 0 }
        val short = when {
            hiRes && depth != null && khz != null -> "Hi-Res  $depth/$khz"
            hiRes -> "Hi-Res"
            info.format.equals("FLAC", ignoreCase = true) && depth != null -> "FLAC  $depth-bit"
            else -> "Lossless"
        }
        val spoken = buildString {
            append(if (hiRes) "Hi-Res lossless" else "Lossless")
            info.format?.let { append(", $it") }
            depth?.let { append(", $it-bit") }
            khz?.let { append(", $it kilohertz") }
        }
        short to spoken
    } else {
        val kbps = info.bitrateKbps?.takeIf { it > 0 }
        val short = listOfNotNull(info.format, kbps?.let { "$it kbps" }).joinToString(" ").ifBlank { "Lossy" }
        short to listOfNotNull("Lossy", info.format, kbps?.let { "$it kilobits per second" }).joinToString(", ")
    }
}

/**
 * One line under the title (critique U1): why this song (from the mix), and
 * the file's quality as a tag at the end. Tapping the reason or the tag shows
 * the full format card below.
 */
@Composable
internal fun ReasonFormatLine(
    reason: String?,
    tag: Pair<String, String>?,
    palette: PlayerPalette,
    expanded: Boolean,
    onToggleDetails: () -> Unit,
    modifier: Modifier = Modifier,
    centered: Boolean = false,
) {
    if (reason == null && tag == null) return
    if (LocalDensity.current.fontScale > 1.3f && reason != null && tag != null) {
        // Large text: the reason gets the full width and the tag its own line.
        Column(modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggleDetails), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(reason, style = RoomType.bodySmall, color = palette.muted)
            FormatTag(tag.first, spoken = tag.second)
        }
        return
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = stringResource(if (expanded) R.string.np_hide_details else R.string.np_show_details), onClick = onToggleDetails),
        horizontalArrangement = if (centered) Arrangement.Center else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (reason != null) {
            Icon(
                Icons.Rounded.Info, contentDescription = null,
                tint = palette.muted, modifier = Modifier.padding(end = 6.dp).size(18.dp),
            )
            Text(
                reason,
                style = RoomType.bodySmall,
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (centered) Modifier.weight(1f, fill = false) else Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
        }
        if (tag != null) FormatTag(tag.first, spoken = tag.second)
    }
}

/** 6 → "5.1", 8 → "7.1", 2 → "2.0"; others as a count. */
internal fun channelLayout(channels: Int): String = when (channels) {
    1 -> "1.0"
    2 -> "2.0"
    3 -> "2.1"
    6 -> "5.1"
    8 -> "7.1"
    else -> channels.toString()
}
