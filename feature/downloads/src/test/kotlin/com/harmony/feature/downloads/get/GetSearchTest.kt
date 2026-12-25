package com.harmony.feature.downloads.get

import com.harmony.core.model.Song
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.SpotiFlacSearchCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** R5 and R6 as plain rules: which result goes on top, and what the library already has. */
class GetSearchTest {
    private fun song(id: String, title: String, artist: String = "Mira Sol", durationMs: Long = 168_000) =
        SpotiFlacSearchCandidate(metadataId = id, artist = artist, title = title, album = "Harbour Lights",
            durationMs = durationMs, thumbnailUrl = null, matchScore = 0)

    private fun album(id: String, title: String, artist: String = "Mira Sol", tracks: Int = 9) =
        AlbumEdition(id = id, title = title, artist = artist, cover = "", trackCount = tracks)

    private fun mine(id: Long, title: String, album: String = "Harbour Lights", bitDepth: Int? = 24, durationMs: Long = 168_000) = Song(
        id = id, uri = "content://library/$id", title = title, artist = "Mira Sol", album = album, albumId = 0,
        albumArtist = null, composer = null, year = null, genre = null, discNumber = null, trackNumber = null,
        durationMs = durationMs, bitrateKbps = null, sampleRateHz = 96_000, bitDepth = bitDepth, channels = 2,
        artworkUri = null, embeddedLyrics = null, replayGainTrackDb = null, replayGainAlbumDb = null,
    )

    @Test fun searchingStartsAtThreeLetters() {
        assertFalse(GetSearch.searchable("ni"))
        assertFalse(GetSearch.searchable("  n  "))
        assertTrue(GetSearch.searchable("nig"))
    }

    @Test fun theFirstSongGoesOnTopAndIsNotListedTwice() {
        val r = GetSearch.combine("night", listOf(song("1", "Night Ferry"), song("2", "Night Bus")), emptyList(), emptyList())
        assertEquals("1", (r.top as TopHit.OfSong).hit.candidate.metadataId)
        assertEquals(listOf("2"), r.songs.map { it.candidate.metadataId })
    }

    @Test fun anAlbumNamedExactlyGoesOnTopOfSongsThatOnlyContainTheWords() {
        val r = GetSearch.combine(
            "harbour lights",
            listOf(song("1", "Lights Out"), song("2", "Harbour")),
            listOf(album("a", "Harbour Lights"), album("b", "Harbour Lights (Live)")),
            emptyList(),
        )
        assertEquals("a", (r.top as TopHit.OfAlbum).hit.edition.id)
        assertEquals(listOf("1", "2"), r.songs.map { it.candidate.metadataId })
        assertEquals(listOf("b"), r.albums.map { it.edition.id })
    }

    @Test fun aSongNamedExactlyWinsOverAnAlbumOfTheSameName() {
        val r = GetSearch.combine("mira sol night ferry", listOf(song("1", "Night Bus"), song("2", "Night Ferry")),
            listOf(album("a", "Night Ferry")), emptyList())
        assertEquals("2", (r.top as TopHit.OfSong).hit.candidate.metadataId)
    }

    @Test fun fiveSongsAndThreeAlbumsAreShownAndTheRestWaitBehindMore() {
        val songs = (1..9).map { song("$it", "Song $it") }
        val albums = (1..6).map { album("a$it", "Album $it") }
        val r = GetSearch.combine("song", songs, albums, emptyList())
        assertEquals(5, r.songs.size)
        assertEquals(3, r.moreSongs) // 9 minus the top one minus 5
        assertEquals(3, r.albums.size)
        assertEquals(3, r.moreAlbums)
        val all = GetSearch.combine("song", songs, albums, emptyList(), allSongs = true, allAlbums = true)
        assertEquals(8, all.songs.size)
        assertEquals(0, all.moreSongs)
        assertEquals(6, all.albums.size)
    }

    @Test fun theSameResultFromTwoSourcesIsShownOnce() {
        val r = GetSearch.combine("x song", listOf(song("1", "A"), song("1", "A"), song("2", "B")),
            listOf(album("a", "X"), album("a", "X")), emptyList())
        assertEquals(1, r.songs.size)
        assertEquals(1, r.albums.size + if (r.top is TopHit.OfAlbum) 1 else 0)
    }

    @Test fun aSongTheLibraryHasInLosslessIsMarkedOwned() {
        val r = GetSearch.combine("night", listOf(song("1", "Night Ferry"), song("2", "Night Bus")), emptyList(),
            listOf(mine(7, "Night Ferry")))
        assertEquals(7L, (r.top as TopHit.OfSong).hit.owned?.id)
        assertNull(r.songs.single().owned)
    }

    @Test fun aLossyCopyInTheLibraryDoesNotCountWhenTheCeilingIsLossless() {
        val library = listOf(mine(7, "Night Ferry", bitDepth = null))
        assertNull((GetSearch.combine("night", listOf(song("1", "Night Ferry")), emptyList(), library).top as TopHit.OfSong).hit.owned)
        assertEquals(7L, (GetSearch.combine("night", listOf(song("1", "Night Ferry")), emptyList(), library, lossless = false)
            .top as TopHit.OfSong).hit.owned?.id)
    }

    @Test fun anAlbumCountsTheSongsAlreadyHereWhateverTheEdition() {
        val library = (1..7).map { mine(it.toLong(), "Track $it", album = if (it < 4) "Harbour Lights" else "Harbour Lights (Deluxe)") } +
            mine(99, "Other", album = "Elsewhere")
        val hit = AlbumHit(album("a", "Harbour Lights"), GetSearch.ownedOf(album("a", "Harbour Lights"), library))
        assertEquals(7, hit.owned)
        assertEquals(2, hit.missing)
        assertFalse(hit.complete)
        assertTrue(AlbumHit(album("a", "Harbour Lights", tracks = 7), 7).complete)
        assertEquals("another artist's album of the same name is not ours", 0,
            GetSearch.ownedOf(album("b", "Harbour Lights", artist = "Someone Else"), library))
    }

    @Test fun nothingFoundIsEmpty() {
        val r = GetSearch.combine("zzzz", emptyList(), emptyList(), emptyList())
        assertTrue(r.isEmpty)
        assertNull(r.top)
    }
}
