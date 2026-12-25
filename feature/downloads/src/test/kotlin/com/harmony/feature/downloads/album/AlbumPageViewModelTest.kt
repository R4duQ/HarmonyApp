package com.harmony.feature.downloads.album

import com.harmony.core.model.Song
import com.harmony.domain.library.repository.AlbumJourney
import com.harmony.domain.library.repository.AlbumJourneyTrack
import com.harmony.feature.downloads.AlbumBatch
import com.harmony.feature.downloads.AlbumBatches
import com.harmony.feature.downloads.AlbumDownloadPolicy
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.AlbumTrackStatus
import com.harmony.feature.downloads.AlbumWork
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.get.GetChoice
import com.harmony.feature.downloads.get.GetSource
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The album page's behaviour against a hand-written backend: what is looked up, saved and asked for. */
@OptIn(ExperimentalCoroutinesApi::class)
class AlbumPageViewModelTest {
    private val backend = FakeBackend()
    private val original = AlbumEdition("1", "Harbour Lights", "Mira Sol", "", 3, "album")
    private val deluxe = AlbumEdition("2", "Harbour Lights (Deluxe Edition)", "Mira Sol", "", 4, "album")
    private val fromDiscover = AlbumPageArgs("discover-7", "Harbour Lights", "Mira Sol")

    private fun TestScope.open(args: AlbumPageArgs = fromDiscover): AlbumPageViewModel =
        AlbumPageViewModel(backend, backgroundScope).also { it.open(args); runCurrent() }

    @Test fun theClosestEditionOpensByItselfAndLookingSavesNothing() = runTest {
        backend.found = listOf(deluxe, original)
        val state = open().state.value
        assertEquals("1", state.editionId)
        assertEquals(AlbumHead.READY, state.head)
        assertEquals(3, state.chosen)
        assertTrue(state.canPickEdition)
        assertFalse(state.saved)
        assertTrue(backend.saved.isEmpty())
    }

    @Test fun getSavesTheAlbumAndQueuesItInOneTap() = runTest {
        backend.found = listOf(original)
        val vm = open()
        vm.get(); runCurrent()
        assertEquals(listOf("discover-7"), backend.saved)
        assertEquals(listOf(Queued("discover-7", DownloadSource.SPOTIFLAC, SpotiFlacOutputFormat.FLAC_HI_RES_96, false)), backend.queued)
        assertEquals(AlbumHead.GETTING, vm.state.value.head)
    }

    @Test fun songsTheLibraryHasAreNotGotAgain() = runTest {
        backend.found = listOf(original)
        backend.library.value = listOf(song(5, "Song 2"))
        val state = open().state.value
        assertEquals(1, state.owned)
        assertEquals(2, state.chosen)
        assertEquals("content://library/5", state.album!!.tracks[1].track.uri)
    }

    @Test fun choosingSongsWorksBeforeAnythingIsSaved() = runTest {
        backend.found = listOf(original)
        val vm = open(fromDiscover.copy(choosing = true))
        assertEquals(AlbumHead.CHOOSING, vm.state.value.head)
        vm.select("1-2", false); vm.select("1-3", false); runCurrent()
        assertEquals(1, vm.state.value.chosen)
        assertTrue(backend.saved.isEmpty())
        vm.get(); runCurrent()
        assertEquals(listOf("1-1"), backend.journeys.value.single().selectedMissing.map { it.id })
        assertFalse(vm.state.value.choosing)
    }

    @Test fun chooseNoneThenAll() = runTest {
        backend.found = listOf(original)
        val vm = open(fromDiscover.copy(choosing = true))
        vm.select(null, false); runCurrent()
        assertEquals(0, vm.state.value.chosen)
        assertEquals(AlbumHead.CHOOSING, vm.state.value.head)
        vm.select(null, true); runCurrent()
        assertEquals(3, vm.state.value.chosen)
    }

    @Test fun anAlbumFromAddMovesToItsNewEditionsId() = runTest {
        backend.editions["1"] = original
        backend.found = listOf(original, deluxe)
        val vm = open(AlbumPageArgs("downloads-deezer-1", "", ""))
        assertEquals("Harbour Lights", vm.state.value.title)
        vm.pickEdition(deluxe); runCurrent()
        assertEquals("2", vm.state.value.editionId)
        assertEquals(4, vm.state.value.songs)
        vm.get(); runCurrent()
        assertEquals("downloads-deezer-2", backend.queued.single().id)
    }

    @Test fun anAlbumFromDiscoverKeepsItsIdOnAnotherEdition() = runTest {
        backend.found = listOf(original, deluxe)
        val vm = open()
        vm.pickEdition(deluxe); runCurrent()
        vm.get(); runCurrent()
        assertEquals("discover-7", backend.queued.single().id)
        assertEquals("2", backend.journeys.value.single().editionId)
    }

    @Test fun whatAddChoseIsUsedAndSettingsOtherwise() = runTest {
        backend.found = listOf(original)
        backend.wifiOnly.value = true
        val vm = open()
        assertTrue(vm.state.value.wifiOnly)
        vm.get(GetChoice(format = SpotiFlacOutputFormat.MP3_320, wifiOnly = false)); runCurrent()
        assertEquals(Queued("discover-7", DownloadSource.SPOTIFLAC, SpotiFlacOutputFormat.MP3_320, false), backend.queued.single())
    }

    @Test fun soulseekSignedOutSaysSoAndQueuesNothing() = runTest {
        backend.found = listOf(original)
        backend.soulseek.value = SoulseekConnectionStatus.DISCONNECTED
        val vm = open()
        vm.get(GetChoice(source = GetSource.SOULSEEK)); runCurrent()
        assertTrue(backend.queued.isEmpty())
        assertEquals(AlbumMessage.SOULSEEK_OFF, vm.state.value.message)
        assertTrue(vm.state.value.soulseekBlocked)
        backend.soulseek.value = SoulseekConnectionStatus.CONNECTED
        runCurrent()
        assertFalse(vm.state.value.soulseekBlocked)
        // Soulseek has no Hi-Res to ask for.
        assertEquals(SpotiFlacOutputFormat.FLAC_LOSSLESS, vm.state.value.format)
    }

    @Test fun nothingFoundAndNoAnswerAreTwoThings() = runTest {
        val none = open()
        assertTrue(none.state.value.notFound)
        backend.searchFails = true
        val failed = open()
        assertFalse(failed.state.value.notFound)
        assertEquals(AlbumMessage.FAILED, failed.state.value.message)
        backend.searchFails = false
        backend.found = listOf(original)
        failed.searchAgain(); runCurrent()
        assertEquals(AlbumHead.READY, failed.state.value.head)
        assertNull(failed.state.value.message)
    }

    @Test fun offlineItWaitsAndLooksWhenTheInternetReturns() = runTest {
        backend.online.value = false
        backend.found = listOf(original)
        val vm = open()
        assertEquals(AlbumHead.FINDING, vm.state.value.head)
        assertEquals(0, backend.searches)
        backend.online.value = true
        runCurrent()
        assertEquals(AlbumHead.READY, vm.state.value.head)
    }

    @Test fun pauseResumeRetryAndSkipReachTheQueue() = runTest {
        backend.found = listOf(original)
        val vm = open()
        vm.get(); runCurrent()
        vm.skip("1-3"); runCurrent()
        vm.pause(); runCurrent()
        vm.resume(); runCurrent()
        vm.retry("1-2"); runCurrent()
        assertEquals(listOf("skip 1-3", "pause", "resume", "retry 1-2"), backend.calls)
    }

    @Test fun aCheckOpensThePageOnceAndTheAlbumContinuesAfterIt() = runTest {
        backend.journeys.value = listOf(album("discover-7", original).let { a -> a.copy(tracks = a.tracks.map { it.copy(status = AlbumTrackStatus.VERIFY) }) })
        backend.checkUrl = "https://check.example"
        val vm = open()
        assertEquals(AlbumHead.NEEDS_CHECK, vm.state.value.head)
        // Another page's check passing is not this album's.
        backend.checksPassed.emit(Unit); runCurrent()
        assertTrue(backend.calls.isEmpty())
        vm.check(); runCurrent()
        assertEquals("https://check.example", vm.state.value.checkUrl)
        vm.checkOpened(); runCurrent()
        assertNull(vm.state.value.checkUrl)
        backend.checksPassed.emit(Unit); runCurrent()
        assertEquals(listOf("resume"), backend.calls)
    }

    @Test fun noBrowserIsSaidAndNothingWaits() = runTest {
        backend.journeys.value = listOf(album("discover-7", original))
        backend.checkUrl = "https://check.example"
        val vm = open()
        vm.check(); runCurrent()
        vm.checkOpened(AlbumMessage.NO_BROWSER); runCurrent()
        assertEquals(AlbumMessage.NO_BROWSER, vm.state.value.message)
        backend.checksPassed.emit(Unit); runCurrent()
        assertTrue(backend.calls.isEmpty())
    }

    @Test fun onceASongCameInTheEditionStays() = runTest {
        backend.found = listOf(original, deluxe)
        backend.journeys.value = listOf(album("discover-7", original).let { a ->
            a.copy(tracks = a.tracks.mapIndexed { i, t -> if (i == 0) t.copy(uri = "content://x", downloaded = true, status = AlbumTrackStatus.DOWNLOADED) else t })
        })
        val state = open().state.value
        assertFalse(state.canPickEdition)
        assertEquals(0, backend.searches)
        assertTrue(state.saved)
    }

    @Test fun stoppedKeepsWhatCameAndSaysSo() = runTest {
        backend.found = listOf(original)
        val vm = open()
        vm.get(); runCurrent()
        vm.stop(); runCurrent()
        assertEquals(listOf("cancel"), backend.calls)
        assertEquals(AlbumMessage.STOPPED, vm.state.value.message)
    }

    @Test fun playBeforeTheLibraryKnowsTheFilesSaysSo() = runTest {
        backend.found = listOf(original)
        backend.playable = false
        val vm = open()
        vm.play(shuffle = true); runCurrent()
        assertEquals(AlbumMessage.NOT_INDEXED, vm.state.value.message)
    }

    private fun song(id: Long, title: String) = Song(
        id = id, uri = "content://library/$id", title = title, artist = "Mira Sol", album = "Harbour Lights", albumId = 0,
        albumArtist = null, composer = null, year = null, genre = null, discNumber = null, trackNumber = null,
        durationMs = 200_000, bitrateKbps = null, sampleRateHz = 96_000, bitDepth = 24, channels = 2,
        artworkUri = null, embeddedLyrics = null, replayGainTrackDb = null, replayGainAlbumDb = null,
    )

    private data class Queued(val id: String, val source: DownloadSource, val format: SpotiFlacOutputFormat, val wifi: Boolean)

    private class FakeBackend : AlbumBackend {
        var found = emptyList<AlbumEdition>()
        val editions = mutableMapOf<String, AlbumEdition>()
        var searchFails = false
        var searches = 0
        var checkUrl: String? = null
        var playable = true
        val saved = mutableListOf<String>()
        val queued = mutableListOf<Queued>()
        val calls = mutableListOf<String>()

        override val online = MutableStateFlow(true)
        override val journeys = MutableStateFlow<List<AlbumJourney>>(emptyList())
        override val batches = MutableStateFlow<List<AlbumBatch>>(emptyList())
        override val library = MutableStateFlow<List<Song>>(emptyList())
        override val favourites = MutableStateFlow<Set<String>>(emptySet())
        override val soulseek = MutableStateFlow(SoulseekConnectionStatus.CONNECTED)
        override val ceiling = MutableStateFlow(SpotiFlacOutputFormat.FLAC_HI_RES_96)
        override val wifiOnly = MutableStateFlow(false)
        override val checksPassed = MutableSharedFlow<Unit>()

        override suspend fun search(title: String, artist: String, aliases: Set<String>): List<AlbumEdition> {
            searches++
            if (searchFails) throw IOException("down")
            return found
        }
        override suspend fun edition(deezerId: String) = editions[deezerId]
        override suspend fun load(albumId: String, edition: AlbumEdition) = album(albumId, edition)
        override suspend fun save(album: AlbumJourney) {
            saved += album.id
            journeys.value = journeys.value.filterNot { it.id == album.id } + album
        }
        override suspend fun queue(albumId: String, source: DownloadSource, format: SpotiFlacOutputFormat, wifiOnly: Boolean): Int {
            queued += Queued(albumId, source, format, wifiOnly)
            journeys.value = journeys.value.map { if (it.id == albumId) it.copy(queuedAt = 1L) else it }
            batches.value = journeys.value.map { AlbumBatches.of(it, AlbumWork.RUNNING, processing = true, live = null) }
            return 1
        }
        override suspend fun pause(albumId: String) { calls += "pause" }
        override suspend fun resume(albumId: String) { calls += "resume" }
        override suspend fun cancel(albumId: String) { calls += "cancel" }
        override suspend fun retryTrack(albumId: String, trackId: String) { calls += "retry $trackId" }
        override suspend fun skipTrack(albumId: String, trackId: String) { calls += "skip $trackId" }
        override suspend fun select(albumId: String, trackId: String?, selected: Boolean) {
            journeys.value = journeys.value.map { a ->
                val ids = AlbumDownloadPolicy.selectedIds(a, trackId, selected)
                a.copy(tracks = a.tracks.map { it.copy(selectedForDownload = it.id in ids) })
            }
        }
        override suspend fun play(album: AlbumJourney, shuffle: Boolean) = playable
        override suspend fun toggleFavourite(uri: String) { calls += "heart $uri" }
        override suspend fun check(album: AlbumJourney) = checkUrl
    }

    private companion object {
        fun album(id: String, edition: AlbumEdition) = AlbumJourney(
            id, edition.title, edition.artist, "", edition.id,
            (1..edition.trackCount).map { AlbumJourneyTrack("${edition.id}-$it", "Song $it", "Mira Sol", 200_000L, 1, it) },
        )
    }
}
