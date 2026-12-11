package com.harmony.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TransformOrigin
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.model.OutputForms
import com.harmony.core.model.PlayerState
import com.harmony.core.model.RepeatMode
import com.harmony.core.model.ShuffleMode
import com.harmony.core.model.Song
import com.harmony.core.ui.component.Artwork
import com.harmony.core.ui.component.EditorialPalette
import com.harmony.core.ui.theme.LocalReducedMotion
import com.harmony.feature.player.gesture.GestureMiniActions
import com.harmony.feature.player.gesture.GestureMiniLabels
import com.harmony.feature.player.gesture.GestureMiniPlayer
import com.harmony.feature.player.gesture.MiniTrack
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** How many of the next songs the mini player lists. */
private const val UP_NEXT_COUNT = 8

/**
 * Persistent player above the navigation: the gesture mini player
 * ([GestureMiniPlayer], Figma file rrilnVhuT79ENxaSaCUBnU) fed from the player.
 * Swipe right or tap skip for the next song, swipe left or tap replay to
 * start this one again, tap the song to open Now Playing. It rises into place
 * the first time a song loads and sinks away if the queue is ever cleared.
 *
 * [shown] is false while Now Playing is open. The card then lifts and fades
 * into the player as it opens, and when the player closes the card drops
 * back into place from above, with a little bounce, its record spinning in.
 *
 * The last song is kept while it sinks, so the exit animation has something
 * to show; visibility follows live playback state (including keeping the card
 * up while the queue is non-empty across a brief skip handoff) so it sinks
 * away when the queue is cleared.
 *
 * [palette] is accepted so the call site stays the same; the card has its
 * own colours, set against the page's light or dark background.
 */
@Composable
fun MiniPlayer(
    onExpand: () -> Unit,
    @Suppress("UNUSED_PARAMETER") palette: EditorialPalette,
    shown: Boolean = true,
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val state by viewModel.playerState.collectAsStateWithLifecycle()

    var lastSong by remember { mutableStateOf<Song?>(null) }
    state.currentSong?.let { lastSong = it }
    val song = lastSong

    // Whether the card is (or last was) hidden because Now Playing opened, rather than because there was no song.
    var hiddenByPlayer by remember { mutableStateOf(false) }
    LaunchedEffect(shown) {
        if (!shown) {
            hiddenByPlayer = true
        } else {
            delay(900) // long enough for the return to play out
            hiddenByPlayer = false
        }
    }
    val intoPlayer = !shown || hiddenByPlayer

    val hasActiveTrack = state.currentSong != null || (lastSong != null && state.queue.isNotEmpty())

    AnimatedVisibility(
        visible = hasActiveTrack && shown,
        enter = if (intoPlayer) {
            // Back from Now Playing: dropping in from above, following the player down.
            slideInVertically(spring(dampingRatio = 0.6f, stiffness = 260f)) { -it / 2 } +
                fadeIn(tween(220)) + scaleIn(spring(dampingRatio = 0.6f, stiffness = 260f), initialScale = 1.08f)
        } else {
            slideInVertically(spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow)) { it } +
                fadeIn(tween(300)) + scaleIn(initialScale = 0.92f)
        },
        exit = if (intoPlayer) {
            // Into Now Playing: rising and swelling as the player grows up out of it.
            slideOutVertically(tween(260, easing = FastOutSlowInEasing)) { -it / 2 } +
                fadeOut(tween(200, delayMillis = 40)) +
                scaleOut(tween(260), targetScale = 1.1f, transformOrigin = TransformOrigin(0.5f, 1f))
        } else {
            slideOutVertically(tween(250)) { it } + fadeOut(tween(200)) + scaleOut(targetScale = 0.92f)
        },
    ) {
        if (song == null) return@AnimatedVisibility
        val next = nextSong(state)
        val previous = previousSong(state)
        val labels = GestureMiniLabels(
            nowPlaying = stringResource(R.string.player_mini_spoken, song.title, song.artist),
            state = stringResource(if (state.isPlaying) R.string.player_state_playing else R.string.player_state_paused),
            next = stringResource(R.string.player_next),
            replay = stringResource(R.string.player_restart),
            play = stringResource(R.string.player_play),
            pause = stringResource(R.string.player_pause),
            open = stringResource(R.string.player_open),
            previous = stringResource(R.string.player_previous),
        )
        val actions = remember(viewModel, onExpand) {
            GestureMiniActions(
                onSkip = viewModel::onNext,
                // The same song from the start, in the same place in the queue; playing or paused as it was.
                onReplay = { viewModel.onSeek(0L) },
                // Within a song's first 5 s the player goes back a song (its maxSeekToPreviousPosition is 5 s too).
                onPrevious = viewModel::onPrevious,
                onPlayPause = viewModel::onPlayPause,
                onExpand = onExpand,
            )
        }
        GestureMiniPlayer(
            current = song.toMiniTrack(),
            next = next?.toMiniTrack(),
            previous = previous?.toMiniTrack(),
            isPlaying = state.isPlaying,
            progress = { if (state.durationMs > 0) state.positionMs.toFloat() / state.durationMs else 0f },
            positionMs = { state.positionMs },
            durationMs = { state.durationMs },
            actions = actions,
            labels = labels,
            reducedMotion = LocalReducedMotion.current,
            // Figma's 388 dp player sits 12 dp in from each side of a 412 dp phone.
            modifier = Modifier.padding(horizontal = 12.dp),
        ) { track, modifier ->
            val s = track.artwork as? Song
            Artwork(s?.artworkUri, contentDescription = null, modifier = modifier, cornerRadius = 10.dp)
        }
    }
}

/** The song the left button goes back to in a song's first 5 s: the one before it in the queue. */
internal fun previousSong(state: PlayerState): Song? = state.queue.getOrNull(state.queueIndex - 1)

/** The song a skip goes to: the next in the queue, or the first again when the queue repeats. */
internal fun nextSong(state: PlayerState): Song? =
    state.queue.getOrNull(state.queueIndex + 1)
        ?: if (state.repeatMode == RepeatMode.ALL && state.queue.size > 1) state.queue.first() else null

private fun Song.toMiniTrack() = MiniTrack(key = id, title = title, artist = artist, artwork = this)

/**
 * The line under the mini player's title, in plain words and from live data
 * only. A running online or combined mix comes first ([mixStatus]): whether
 * the next song is being prepared, will start by itself, or the library
 * plays on and why. Otherwise why Smart Shuffle picked this song, and
 * whether the equalizer is adjusting itself to it. Null when nothing applies.
 */
internal fun miniTelemetryLine(
    decision: com.harmony.core.model.QueuedDecision?,
    liveSpectralEq: Boolean,
    mixStatus: MixStatusUi? = null,
): String? {
    if (mixStatus != null) return mixStatus.text
    val parts = buildList {
        pickReason(decision)?.let(::add)
        if (liveSpectralEq) add("Equalizer tuning to this song")
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** The songs after the current one, with their queue positions; wraps round when the whole queue repeats. */
internal fun upNext(state: PlayerState, count: Int = UP_NEXT_COUNT): List<Pair<Int, Song>> {
    val queue = state.queue
    val current = state.queueIndex
    if (current < 0 || queue.isEmpty()) return emptyList()
    val after = (current + 1 until queue.size).map { it to queue[it] }
    val wrapped = if (state.repeatMode == RepeatMode.ALL) (0 until current).map { it to queue[it] } else emptyList()
    return (after + wrapped).take(count)
}
