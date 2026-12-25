package com.harmony.feature.downloads.get

import com.harmony.core.model.Song
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.AlbumTrackMatcher
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SpotiFlacSearchCandidate
import com.harmony.feature.downloads.queue.MusicLink
import com.harmony.feature.downloads.queue.OwnedSongs

/** A song found by Add's search, and the library's copy of it when it has one (R6). */
data class SongHit(val candidate: SpotiFlacSearchCandidate, val owned: Song? = null) {
    val key: String get() = "song:${candidate.metadataId}"
    val track: IdentifiedTrack
        get() = IdentifiedTrack(
            artist = candidate.artist,
            title = candidate.title,
            sourceTitle = "${candidate.artist} - ${candidate.title}",
            thumbnailUrl = candidate.thumbnailUrl,
            album = candidate.album,
            durationMs = candidate.durationMs,
            isrc = candidate.isrc,
            metadataId = candidate.metadataId,
            tidalId = candidate.tidalId,
        )
}

/** An album found by Add's search, with how many of its songs the library already has (R6). */
data class AlbumHit(val edition: AlbumEdition, val owned: Int = 0) {
    val key: String get() = "album:${edition.id}"
    val total: Int get() = edition.trackCount
    /** Every song is here: [Play] instead of [Get]. */
    val complete: Boolean get() = total > 0 && owned >= total
    /** The songs a Get would fetch ("Get 2"); the whole album when the count is unknown. */
    val missing: Int get() = if (total > 0) (total - owned).coerceAtLeast(0) else 0
}

/** The card above the lists: the best song or the best album (R5). */
sealed interface TopHit {
    data class OfSong(val hit: SongHit) : TopHit
    data class OfAlbum(val hit: AlbumHit) : TopHit
}

/**
 * What Add shows for a query, in R5's order: the link card, the top result,
 * songs (5, then More), albums (3, then More). Nothing behind tabs.
 */
data class GetResults(
    val query: String,
    val link: MusicLink? = null,
    val top: TopHit? = null,
    val songs: List<SongHit> = emptyList(),
    val albums: List<AlbumHit> = emptyList(),
    /** How many more each list holds behind its More row. */
    val moreSongs: Int = 0,
    val moreAlbums: Int = 0,
) {
    val isEmpty: Boolean get() = link == null && top == null && songs.isEmpty() && albums.isEmpty()
}

/**
 * Add's one search (R5, R6), as plain rules: when to search, which result
 * goes on top, what the library already has. No network, no state: the
 * view model asks, then shows.
 */
object GetSearch {
    /** Songs and albums are searched from this many characters. */
    const val MIN_CHARS = 3
    const val SONGS_SHOWN = 5
    const val ALBUMS_SHOWN = 3

    /** Text that starts a search: long enough, and not a link (a link is recognised instead). */
    fun searchable(text: String): Boolean = text.trim().length >= MIN_CHARS

    fun combine(
        query: String,
        songs: List<SpotiFlacSearchCandidate>,
        albums: List<AlbumEdition>,
        library: List<Song>,
        /** The ceiling is lossless: a lossy copy in the library does not count as owned. */
        lossless: Boolean = true,
        allSongs: Boolean = false,
        allAlbums: Boolean = false,
    ): GetResults {
        val owned = OwnedSongs(library)
        val songHits = songs.distinctBy { it.metadataId }.map { SongHit(it, owned.find(SongHit(it).track, lossless)) }
        val albumHits = albums.distinctBy { it.id }.map { AlbumHit(it, ownedOf(it, library)) }
        val top = top(query, songHits, albumHits)
        val restSongs = songHits.filterNot { top is TopHit.OfSong && it.key == top.hit.key }
        val restAlbums = albumHits.filterNot { top is TopHit.OfAlbum && it.key == top.hit.key }
        val shownSongs = if (allSongs) restSongs else restSongs.take(SONGS_SHOWN)
        val shownAlbums = if (allAlbums) restAlbums else restAlbums.take(ALBUMS_SHOWN)
        return GetResults(
            query = query.trim(),
            top = top,
            songs = shownSongs,
            albums = shownAlbums,
            moreSongs = restSongs.size - shownSongs.size,
            moreAlbums = restAlbums.size - shownAlbums.size,
        )
    }

    /**
     * The album when the query names it and no song is named as exactly
     * ("kind of blue"), else the first song, else the first album.
     */
    fun top(query: String, songs: List<SongHit>, albums: List<AlbumHit>): TopHit? {
        val wanted = AlbumTrackMatcher.key(query)
        fun names(title: String, artist: String): Boolean {
            val t = AlbumTrackMatcher.key(title)
            val a = AlbumTrackMatcher.key(artist)
            return wanted == t || wanted == "$a $t" || wanted == "$t $a"
        }
        val exactSong = songs.firstOrNull { names(it.candidate.title, it.candidate.artist) }
        val exactAlbum = albums.firstOrNull { names(it.edition.title, it.edition.artist) }
        return when {
            exactSong != null -> TopHit.OfSong(exactSong)
            exactAlbum != null -> TopHit.OfAlbum(exactAlbum)
            songs.isNotEmpty() -> TopHit.OfSong(songs.first())
            albums.isNotEmpty() -> TopHit.OfAlbum(albums.first())
            else -> null
        }
    }

    /** Songs of [edition] in the library: the same album title (editions aside) by the same artist. */
    fun ownedOf(edition: AlbumEdition, library: List<Song>): Int {
        val album = AlbumTrackMatcher.albumKey(edition.title)
        val artist = AlbumTrackMatcher.key(edition.artist)
        if (album.isBlank() || artist.isBlank()) return 0
        return library.count { song ->
            AlbumTrackMatcher.albumKey(song.album) == album &&
                (AlbumTrackMatcher.key(song.albumArtist ?: song.artist) == artist || AlbumTrackMatcher.key(song.artist) == artist)
        }
    }
}
