package com.harmony.feature.downloads.queue

import com.harmony.core.model.Song
import com.harmony.feature.downloads.IdentifiedTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Problem 6: a song asked for on its own is checked against the library first (R6). */
class OwnedSongsTest {
    private fun song(id: Long, title: String, artist: String, ms: Long = 200_000, bitDepth: Int? = 16, rate: Int? = 44_100) = Song(
        id = id, uri = "content://$id", title = title, artist = artist, album = "Album", albumId = 1, albumArtist = null,
        composer = null, year = null, genre = null, discNumber = null, trackNumber = null, durationMs = ms,
        bitrateKbps = null, sampleRateHz = rate, bitDepth = bitDepth, channels = 2, artworkUri = null,
        embeddedLyrics = null, replayGainTrackDb = null, replayGainAlbumDb = null,
    )

    private fun track(title: String, artist: String, ms: Long = 200_000, sourceTitle: String = "") =
        IdentifiedTrack(artist = artist, title = title, sourceTitle = sourceTitle, durationMs = ms)

    private val library = OwnedSongs(listOf(
        song(1, "Get Lucky", "Daft Punk"),
        song(2, "Halo", "Beyoncé"),
        song(3, "Around the World (Live)", "Daft Punk"),
        song(4, "One Kiss", "Calvin Harris & Dua Lipa", bitDepth = 16),
        song(5, "One Kiss", "Calvin Harris", bitDepth = 24, rate = 96_000),
    ))

    @Test fun theSameRecordingIsFoundDespiteCreditsAndAccents() {
        assertEquals(1L, library.find(track("Get Lucky (feat. Pharrell Williams)", "Daft Punk feat. Pharrell Williams"))?.id)
        assertEquals(2L, library.find(track("Halo", "Beyonce"))?.id)
    }

    @Test fun anotherVersionIsAnotherSong() {
        assertNull(library.find(track("Around the World", "Daft Punk")))
        assertEquals(3L, library.find(track("Around the World (Live)", "Daft Punk"))?.id)
        assertNull(library.find(track("Get Lucky (Radio Edit)", "Daft Punk")))
    }

    @Test fun aDifferentLengthIsADifferentRecording() {
        assertNull(library.find(track("Get Lucky", "Daft Punk", ms = 369_000)))
        assertEquals(1L, library.find(track("Get Lucky", "Daft Punk", ms = 203_000))?.id)
        // A song whose length is not known matches on the rest.
        assertEquals(1L, library.find(track("Get Lucky", "Daft Punk", ms = 0))?.id)
    }

    @Test fun theBestCopyIsTheOneShown() {
        assertEquals(5L, library.find(track("One Kiss", "Calvin Harris"))?.id)
    }

    @Test fun aSongWithNoArtistIsNeverOwned() {
        assertNull(library.find(track("Get Lucky", "")))
        assertNull(library.find(track("", "", sourceTitle = "Get Lucky")))
    }

    @Test fun theSourceTitleStandsInForAMissingTitle() {
        assertEquals(2L, library.find(track("", "Beyoncé", sourceTitle = "Halo"))?.id)
    }

    @Test fun aLossyCopyDoesNotStopALosslessDownload() {
        val mp3Only = OwnedSongs(listOf(song(9, "Get Lucky", "Daft Punk", bitDepth = null)))
        assertNull(mp3Only.find(track("Get Lucky", "Daft Punk"), lossless = true))
        assertEquals(9L, mp3Only.find(track("Get Lucky", "Daft Punk"), lossless = false)?.id)
        assertEquals(1L, library.find(track("Get Lucky", "Daft Punk"), lossless = true)?.id)
    }

    @Test fun anotherArtistWithTheSameTitleIsNotOwned() {
        assertNull(library.find(track("Halo", "Depeche Mode")))
    }
}
