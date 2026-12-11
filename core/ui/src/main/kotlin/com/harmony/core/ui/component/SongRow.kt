package com.harmony.core.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harmony.core.model.Song
import java.util.Locale

/**
 * The list row used by every song list in the app.
 *
 * Optional swipe-right-to-queue: when [onSwipeToQueue] is provided, dragging
 * the row rightward reveals a "Play next" affordance behind it and commits on
 * release past a threshold, then springs back (the row is NOT dismissed —
 * queueing doesn't remove the song from the list it lives in). The callback
 * inserts the song immediately after the current track rather than appending
 * to the queue's end.
 *
 * The gesture is opt-in per call site rather than always-on: rows inside the
 * queue sheet and playlist editor already own horizontal/drag semantics of
 * their own, and silently stacking another gesture there would fight them.
 */
@Composable
fun SongRow(
    song: Song,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = false,
    onOverflowClick: (() -> Unit)? = null,
    onSwipeToQueue: (() -> Unit)? = null,
) {
    if (onSwipeToQueue == null) {
        SongRowContent(song, onClick, modifier, isPlaying, onOverflowClick)
        return
    }

    SwipeToQueueRow(
        onQueue = onSwipeToQueue,
        revealBackground = MaterialTheme.colorScheme.primaryContainer,
        revealContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier,
        labelStyle = MaterialTheme.typography.labelLarge,
        icon = Icons.Rounded.QueueMusic,
        iconSize = 24.dp,
        labelStartPadding = 12.dp,
    ) {
        Surface {
            SongRowContent(song, onClick, Modifier, isPlaying, onOverflowClick)
        }
    }
}

@Composable
private fun SongRowContent(
    song: Song,
    onClick: () -> Unit,
    modifier: Modifier,
    isPlaying: Boolean,
    onOverflowClick: (() -> Unit)?,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(
            artworkUri = song.artworkUri,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isPlaying) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${song.artist} · ${formatDuration(song.durationMs)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onOverflowClick != null) {
            IconButton(onClick = onOverflowClick) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "More options")
            }
        } else {
            Spacer(Modifier.width(4.dp))
        }
    }
}

fun formatDuration(ms: Long): String {
    val safeMs = ms.coerceAtLeast(0L)
    val totalSeconds = safeMs / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
}
