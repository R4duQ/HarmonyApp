package com.harmony.feature.player.neu

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import kotlin.math.abs

/*
 * The elapsed time, made steady.
 *
 * The player reports where it is every half second, at no particular moment
 * within the second, so a time read straight from it turns over after half a
 * second, then a second and a half, then a second. And a cross-fade of the
 * whole time dims the digits that stay the same every time one changes.
 * Here the time runs on the screen's own frame clock from the player's last
 * report, so each second turns over a second after the last; and only the
 * digits that change move, rolling like a counter.
 */

/** How far the player may stray from the screen's clock before the clock follows it (a seek, a stall, a skip). */
private const val DRIFT_MS = 700L

private class PlayheadClock(
    var anchorPos: Long,
    var anchorAt: Long = -1L,
    var frameNow: Long = -1L,
    var lastSongId: Long? = null,
)

/**
 * Where the song is, by the frame clock: from the player's last report, run
 * on while [playing]. Reports that agree with it (within [DRIFT_MS]) leave it
 * alone, so it never steps back by the half second the player's polling
 * leaves out; anything else (a seek, a new song, pausing) resets it.
 */
@Composable
internal fun rememberPlayheadMs(positionMs: Long, durationMs: Long, playing: Boolean, songId: Long?, still: Boolean): Long {
    val clock = remember { PlayheadClock(anchorPos = positionMs, lastSongId = songId) }
    var shown by remember { mutableLongStateOf(positionMs) }
    val currentPlaying by rememberUpdatedState(playing)
    val currentDurationMs by rememberUpdatedState(durationMs)

    // A new report: keep running if it agrees, otherwise start again from it.
    LaunchedEffect(positionMs, playing, songId, still) {
        val songChanged = songId != clock.lastSongId
        val predicted = if (clock.anchorAt >= 0 && clock.frameNow >= 0) {
            clock.anchorPos + (clock.frameNow - clock.anchorAt)
        } else {
            clock.anchorPos
        }
        if (songChanged || still || !playing || clock.anchorAt < 0 || abs(positionMs - predicted) > DRIFT_MS) {
            clock.lastSongId = songId
            clock.anchorPos = positionMs
            // The next frame starts the clock from here (the last frame may be long past after a pause).
            clock.anchorAt = -1L
            shown = positionMs
        }
    }
    LaunchedEffect(playing, still) {
        if (!playing || still) return@LaunchedEffect
        while (true) {
            withFrameNanos { nanos ->
                val ms = nanos / 1_000_000
                clock.frameNow = ms
                if (clock.anchorAt < 0) clock.anchorAt = ms
                if (currentPlaying) {
                    val at = clock.anchorPos + (ms - clock.anchorAt)
                    val dur = currentDurationMs
                    val clamped = if (dur > 0) at.coerceIn(0, dur) else at.coerceAtLeast(0)
                    if (clamped / 1000L != shown / 1000L) {
                        shown = clamped
                    }
                }
            }
        }
    }
    return if (still || !playing) positionMs else shown
}

/**
 * [text] in a monospaced face, a fixed [cell] wide per character, where a
 * character that changes rolls: the old one rises out of its cell and the
 * new one rises in from below (falls, when the time went back). The cells
 * are counted from the right, so 9:59 → 10:00 rolls the digits it should.
 */
@Composable
internal fun RollingText(
    text: String,
    style: TextStyle,
    cell: Dp,
    forward: Boolean,
    durationMs: Int,
    modifier: Modifier = Modifier,
    colonCell: Dp = cell * 0.62f,
    cellHeight: Dp? = null,
) {
    val cleanStyle = style.copy(
        letterSpacing = TextUnit.Unspecified,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val n = text.length
        for (fromRight in n - 1 downTo 0) {
            val ch = text[n - 1 - fromRight]
            val w = if (ch == ':') colonCell else cell
            androidx.compose.runtime.key(fromRight) {
                Box(
                    Modifier
                        .width(w)
                        .then(if (cellHeight != null) Modifier.height(cellHeight) else Modifier)
                        .clipToBounds(),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = ch,
                        transitionSpec = {
                            if (durationMs <= 0) {
                                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                            } else {
                                val dir = if (forward) 1 else -1
                                val enter = slideInVertically(tween(durationMs, easing = FigmaEaseOut)) { h -> dir * (h * 0.72f).toInt() } +
                                    fadeIn(tween(durationMs * 2 / 3, easing = FigmaEaseOut))
                                val exit = slideOutVertically(tween(durationMs, easing = FigmaEaseOut)) { h -> -dir * (h * 0.72f).toInt() } +
                                    fadeOut(tween(durationMs / 2, easing = FigmaEaseOut))
                                enter togetherWith exit using SizeTransform(clip = false)
                            }
                        },
                        label = "time-digit",
                    ) { c ->
                        Text(c.toString(), style = cleanStyle, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}
