package com.harmony.feature.downloads.album

import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.get.GetChoice
import com.harmony.feature.downloads.get.GetSource
import com.harmony.feature.downloads.queue.DownloadReason
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The edition rules, what a song's saved note means, and the page's address. */
class AlbumRulesTest {
    private fun edition(id: String, title: String, type: String = "album") = AlbumEdition(id, title, "Mira Sol", "", 9, type)

    @Test fun thePlainAlbumComesBeforeDeluxeAndSingles() {
        val found = listOf(
            edition("3", "Harbour Lights (Deluxe Edition)"), edition("4", "Harbour Lights", "single"),
            edition("1", "Harbour Lights"), edition("2", "Harbour Lights (2022 Remaster)"), edition("1", "Harbour Lights"),
        )
        assertEquals(listOf("1", "3", "2", "4"), AlbumEditions.closestFirst(found, "Harbour Lights").map { it.id })
    }

    @Test fun askingForTheDeluxePutsItFirst() {
        val found = listOf(edition("1", "Harbour Lights"), edition("3", "Harbour Lights (Deluxe Edition)"))
        assertEquals("3", AlbumEditions.closestFirst(found, "Harbour Lights (Deluxe Edition)").first().id)
    }

    @Test fun anEditionIsNamedByWhatItsTitleAdds() {
        assertEquals("Deluxe Edition", AlbumEditions.label("Harbour Lights (Deluxe Edition)"))
        assertEquals("2022 Remaster", AlbumEditions.label("Harbour Lights (2022 Remaster)"))
        assertEquals("Remastered", AlbumEditions.label("Harbour Lights - Remastered"))
        assertNull(AlbumEditions.label("Harbour Lights"))
        assertNull(AlbumEditions.label("Lights (Live at Home)"))
    }

    @Test fun aFailureIsSavedAsAKindAndReadBack() {
        fun trip(e: Throwable, source: DownloadSource = DownloadSource.SPOTIFLAC) = AlbumTrackNote.of(AlbumTrackNote.ofFailure(e, source, 0L))
        assertEquals(
            AlbumTrackNote.Failed(DownloadReason.Problem.DISK_FULL),
            trip(IllegalStateException("Not enough free storage for this track.")),
        )
        assertTrue(trip(IOException("anything")) != null)
        DownloadReason.Problem.entries.forEach { assertEquals(AlbumTrackNote.Failed(it), AlbumTrackNote.of("#" + it.name)) }
        assertEquals(AlbumTrackNote.Offline, AlbumTrackNote.of("#OFFLINE"))
        assertEquals(AlbumTrackNote.Slowed, AlbumTrackNote.of("#SLOWED"))
    }

    @Test fun whatOlderVersionsSavedStillReads() {
        assertNull(AlbumTrackNote.of(null))
        assertEquals(AlbumTrackNote.Failed(DownloadReason.Problem.OTHER), AlbumTrackNote.of("Download failed"))
        assertEquals(AlbumTrackNote.Failed(DownloadReason.Problem.OTHER), AlbumTrackNote.of("#SOMETHING_NEWER"))
        assertEquals(AlbumTrackNote.DolbyKept("Tidal"), AlbumTrackNote.of("Dolby Atmos kept, from Tidal."))
        fun why(text: String) = (AlbumTrackNote.of(text) as AlbumTrackNote.NoDolby).why
        assertEquals(AlbumTrackNote.Why.NO_VERSION, why("No Dolby Atmos: Tidal sent no Dolby audio for this song. (no_dolby_version)"))
        assertEquals(AlbumTrackNote.Why.NO_DECODER, why("No Dolby Atmos: this phone has no Dolby decoder."))
        assertEquals(AlbumTrackNote.Why.NEEDS_CHECK, why("No Dolby Atmos: Tidal wants a check first (above). (verification_required)"))
        assertEquals(AlbumTrackNote.Why.OTHER, why("No Dolby Atmos: the request failed. (x)"))
    }

    @Test fun cdWhereHiResWasAskedIsSaidQuietly() {
        val hiRes = SpotiFlacOutputFormat.FLAC_HI_RES_96
        assertEquals(AlbumTrackNote.AddedInCd, AlbumTrackNote.of(AlbumTrackNote.ofSaved(hiRes, true, 16, 44_100)))
        assertNull(AlbumTrackNote.ofSaved(hiRes, true, 24, 96_000))
        assertNull(AlbumTrackNote.ofSaved(SpotiFlacOutputFormat.FLAC_LOSSLESS, true, 16, 44_100))
        assertNull(AlbumTrackNote.ofSaved(SpotiFlacOutputFormat.MP3_320, false, null, 44_100))
    }

    @Test fun theAddressCarriesWhatAddChose() {
        val choice = GetChoice(format = SpotiFlacOutputFormat.MP3_320, source = GetSource.SOULSEEK, wifiOnly = true)
        val route = AlbumPageRoute.of("downloads-deezer-7", choosing = true, choice = choice)
        assertEquals("album_download/downloads-deezer-7?choose=true&format=MP3_320&source=SOULSEEK&wifi=true", route)
        val args = route.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        assertTrue(AlbumPageRoute.choosing(args::get))
        assertEquals(choice, AlbumPageRoute.choice(args::get))
        assertEquals("album_download/x", AlbumPageRoute.of("x"))
        assertFalse(AlbumPageRoute.choosing { null })
        assertNull(AlbumPageRoute.choice { null })
    }
}
