package com.harmony.feature.downloads.queue

import com.harmony.core.model.Song
import com.harmony.domain.library.discovery.TrackIdentity
import com.harmony.feature.downloads.IdentifiedTrack

/**
 * Whether the library already has a song (11-download-rules.md R6): the same
 * recording, by the rules Discover and the playlists use (TrackIdentity):
 * lead artist, title without featuring credits, the same version (a live,
 * remix or remaster is another song) and a length within 4 s when both are
 * known.
 *
 * A song with no artist is never "owned": a title alone is not enough. When
 * a lossless file is asked for, a lossy copy in the library does not count:
 * the download is an upgrade, not a duplicate.
 */
class OwnedSongs(songs: List<Song>) {
    private val byIdentity: Map<String, List<Song>> = songs
        .filter { it.title.isNotBlank() && it.artist.isNotBlank() }
        .groupBy { TrackIdentity.of(it.title, it.artist, it.durationMs).key }

    /** The library's best copy of [track] ([lossless]: a lossless one), or null when it has none. */
    fun find(track: IdentifiedTrack, lossless: Boolean = false): Song? {
        val title = track.title.ifBlank { track.sourceTitle }
        if (title.isBlank() || track.artist.isBlank()) return null
        // Local files carry no ISRC here, so only the metadata can match.
        val wanted = TrackIdentity.of(title, track.artist, track.durationMs)
        return byIdentity[wanted.key].orEmpty()
            .filter { TrackIdentity.same(wanted, TrackIdentity.of(it.title, it.artist, it.durationMs)) }
            // The library's own rule (AlbumDetailFormat): a bit depth means a lossless file.
            .filter { !lossless || (it.bitDepth ?: 0) > 0 }
            .maxWithOrNull(compareBy<Song>({ it.bitDepth ?: 0 }, { it.sampleRateHz ?: 0 }, { it.bitrateKbps ?: 0 }))
    }
}
