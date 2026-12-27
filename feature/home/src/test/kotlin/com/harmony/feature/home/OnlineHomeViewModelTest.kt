package com.harmony.feature.home

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.MixSource
import com.harmony.core.model.PlayerState
import com.harmony.core.model.Song
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.library.repository.PlaybackHistoryRepository
import com.harmony.domain.online.CandidatePreparer
import com.harmony.domain.online.CatalogArtist
import com.harmony.domain.online.CatalogFailure
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogResult
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.OnlineCatalog
import com.harmony.domain.online.OnlineForYou
import com.harmony.domain.online.OnlineMixFeed
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.PreparedAudio
import com.harmony.domain.playback.KeepStatus
import com.harmony.domain.playback.OnlineSongKeeper
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.PlaybackController
import com.harmony.domain.shuffle.brain.ShuffleBrain
import com.harmony.domain.shuffle.brain.ShuffleBrainLog
import com.harmony.domain.shuffle.SmartQueueManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** The Online page with nothing in the library. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnlineHomeViewModelTest {
    private val settings = SettingsRepository(ApplicationProvider.getApplicationContext<Context>())
    private val player = MutableStateFlow(PlayerState())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var finished = emptyList<Song>()
    private var radio = emptyList<CatalogTrack>()
    @Volatile private var offline = false
    /** The connection is there, and nothing answers in time. */
    @Volatile private var slow = false
    private val main = UnconfinedTestDispatcher()
    private val ahead = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun track(id: String, title: String) = CatalogTrack(id, title, listOf("Mira Sol"), null, null, 200_000, CatalogKind.SONG, null, null)
    private val catalog = object : OnlineCatalog {
        override suspend fun searchSongs(query: String, limit: Int): CatalogResult<List<CatalogTrack>> {
            asked += "search $query"; return CatalogResult.Ok(listOf(track("aaaaaaaaaaa", "Night Ferry")))
        }
        override suspend fun topArtists(): CatalogResult<List<CatalogArtist>> =
            if (offline) CatalogResult.Failed(CatalogFailure.Offline) else CatalogResult.Ok(listOf(CatalogArtist("Mira Sol", null), CatalogArtist("Oda Rivers", null)))
        override suspend fun similarArtists(name: String): CatalogResult<List<CatalogArtist>> {
            asked += "like $name"; return CatalogResult.Ok(listOf(CatalogArtist("Oda Rivers", null), CatalogArtist("Ana Verde", null)))
        }
        override suspend fun moodSongs(mood: String, pick: Int): CatalogResult<List<CatalogTrack>> {
            asked += "mood $mood"; return if (offline) CatalogResult.Failed(CatalogFailure.Offline) else CatalogResult.Ok(listOf(track("eeeeeeeeeee", "Slow Light")))
        }
        override suspend fun radio(videoId: String, limit: Int): CatalogResult<List<CatalogTrack>> {
            if (offline) return CatalogResult.Failed(CatalogFailure.Offline)
            if (slow) return CatalogResult.Failed(CatalogFailure.Timeout)
            asked += "radio $videoId"; return CatalogResult.Ok(radio)
        }
    }

    private inline fun <reified T> fake(crossinline answer: (String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, a -> answer(m.name, a ?: emptyArray()) } as T

    private val library = fake<LibraryRepository> { name, _ -> if (name == "observeSongCount") flowOf(0) else null }
    private val history = fake<PlaybackHistoryRepository> { name, _ -> if (name == "observeRecentlyPlayed") flowOf(emptyList<Song>()) else null }
    private val playback = fake<PlaybackController> { name, a ->
        when (name) {
            "getPlayerState" -> player
            "getPlayOutcomes", "getExternalShuffleRequests" -> emptyFlow<Any>()
            "setQueue" -> { @Suppress("UNCHECKED_CAST") player.value = PlayerState(queue = a[0] as List<Song>, queueIndex = 0, currentSong = (a[0] as List<Song>)[0]); Unit }
            else -> Unit
        }
    }
    private val brain = fake<ShuffleBrain> { name, _ -> if (name == "getAvailable") false else null }
    private val queue = SmartQueueManager(playback, brain, library, history, ShuffleBrainLog.NONE, OnlineMixFeed.NONE).also { it.start(scope) }
    private val keeper = object : OnlineSongKeeper {
        override val status = MutableStateFlow<Map<String, KeepStatus>>(emptyMap())
        override suspend fun keep(song: Song): Song? = null
        override suspend fun finished(song: Song) = 0
        override suspend fun recentlyFinished() = finished
    }
    private var outcome: (CatalogTrack) -> PrepareOutcome = {
        PrepareOutcome.Ready(PreparedAudio("/cache/online-mix/${it.videoId}.m4a", "AAC", null, null, 200_000, 3_000_000, null))
    }

    private val warmed = MutableStateFlow(0)
    private val preparer = object : CandidatePreparer {
        override suspend fun prepare(track: CatalogTrack, onProgress: (Float?) -> Unit) = outcome(track)
        override suspend fun prepareAhead(track: CatalogTrack) { ahead += track.videoId }
        override suspend fun warmUp() { warmed.value++ }
    }

    private fun vm() = OnlineHomeViewModel(ApplicationProvider.getApplicationContext(), settings, catalog, OnlineForYou(catalog), preparer, keeper, history, library, playback, queue)

    @Before fun setUp() {
        radio = listOf(track("bbbbbbbbbbb", "Harbour"))
        Dispatchers.setMain(main)
        runBlocking { settings.setOnlineArtists(emptyList()) }
    }
    @After fun tearDown() { scope.cancel(); Dispatchers.resetMain() }

    @Test fun offAsksNothing() = runBlocking {
        settings.setOnlineMixEnabled(false)
        val vm = vm()
        withTimeout(5_000) { vm.state.first { it.enabled == false } }
        vm.onQuery("Mira"); vm.search(); vm.refresh()
        assertTrue(asked.isEmpty())
        assertEquals(0, warmed.value)
    }

    @Test fun withAnEmptyLibraryASearchedSongPlaysAndStartsAnOnlineMix() = runBlocking {
        settings.setOnlineMixEnabled(true)
        val vm = vm()
        withTimeout(5_000) { vm.state.first { it.enabled == true } }
        vm.onQuery("Mira"); vm.search()
        withTimeout(5_000) { warmed.first { it == 1 } }
        val found = withTimeout(5_000) { vm.state.first { it.results != null } }.results!!
        vm.play(found.single())
        val mix = withTimeout(5_000) { queue.mix.first { it != null } }!!
        assertEquals("ytm:aaaaaaaaaaa", OnlineSongs.keyOf(player.value.currentSong!!.uri))
        assertEquals(MixSource.ONLINE, mix.source)
    }

    @Test fun whatWasPlayedOnlineBringsRecommendations() = runBlocking {
        settings.setOnlineMixEnabled(true)
        finished = listOf(OnlineSongs.song("ccccccccccc", "file:///cache/online-mix/ccccccccccc.m4a", "Driftwood", "Oda Rivers", "", 200_000))
        val vm = vm()
        val s = withTimeout(5_000) { vm.state.first { it.recommended.isNotEmpty() } }
        assertEquals(listOf("bbbbbbbbbbb"), s.recommended.map { it.videoId })
        assertEquals("Oda Rivers", s.because)
        assertEquals(listOf("radio ccccccccccc"), asked.toList())
    }

    @Test fun thePageIsThereAtOnceNextTimeAndAWeakConnectionIsTriedAgain() = runBlocking {
        settings.setOnlineMixEnabled(true)
        finished = listOf(OnlineSongs.song("ccccccccccc", "file:///cache/online-mix/ccccccccccc.m4a", "Driftwood", "Oda Rivers", "", 200_000))
        radio = (10..39).map { CatalogTrack("bbbbbbbbb$it", "Song $it", listOf("Artist $it"), null, null, 200_000, CatalogKind.SONG, null, null) }
        val before = vm()
        val page = withTimeout(5_000) { before.state.first { it.recommended.isNotEmpty() && it.similarArtists.isNotEmpty() && !it.loading } }
        assertEquals("the first song is got ready, once", listOf("bbbbbbbbb10"), ahead.toList())
        slow = true
        radio = listOf(track("ddddddddddd", "Low Tide"))
        val after = vm()
        val weak = withTimeout(5_000) { after.state.first { it.offline && !it.loading } }
        assertTrue(weak.weak)
        assertEquals(page.recommended, weak.recommended)
        assertEquals(page.because, weak.because)
        assertEquals(page.mixes, weak.mixes)
        assertEquals(page.similarArtists, weak.similarArtists)
        slow = false
        main.scheduler.advanceTimeBy(5_001)
        val back = withTimeout(5_000) { after.state.first { !it.offline && !it.loading } }
        assertEquals(listOf("ddddddddddd"), back.recommended.map { it.videoId })
        settings.setOnlineMixEnabled(false)
        withTimeout(5_000) { after.state.first { it.enabled == false } }
        assertEquals("switched off, nothing stays", OnlineHomeState(), SavedOnlinePage(ApplicationProvider.getApplicationContext()).read(OnlineHomeState()))
    }

    @Test fun whatWasFinishedMakesTheOtherSections() = runBlocking {
        settings.setOnlineMixEnabled(true)
        finished = listOf("Driftwood", "Low Tide").mapIndexed { i, t -> OnlineSongs.song("ccccccccc0$i", "file:///cache/online-mix/ccccccccc0$i.m4a", t, "Oda Rivers", "", 200_000) }
        radio = (10..39).map { CatalogTrack("bbbbbbbbb$it", "Song $it", listOf("Artist $it"), null, null, 200_000, CatalogKind.SONG, null, null) }
        val vm = vm()
        val s = withTimeout(5_000) { vm.state.first { it.similarArtists.isNotEmpty() && !it.loading } }
        assertEquals(listOf("Driftwood", "Low Tide"), s.again.map { it.title })
        assertEquals(listOf("Oda Rivers"), s.mixes.map { it.artist })
        assertEquals("Oda Rivers", s.more!!.artist)
        assertEquals(2, s.moreFinished)
        assertEquals("the mix's first song starts the mix", s.mixes[0].tracks[1], s.more!!.tracks[0])
        assertEquals("not one already listened to", listOf("Ana Verde"), s.similarArtists.map { it.name })
        vm.refresh()
        withTimeout(5_000) { vm.state.first { !it.loading } }
        assertEquals("similar artists are asked once", 1, asked.count { it.startsWith("like") })
    }

    @Test fun aMoodShowsItsSongsAndGoesBack() = runBlocking {
        settings.setOnlineMixEnabled(true)
        finished = listOf(OnlineSongs.song("ccccccccccc", "file:///cache/online-mix/ccccccccccc.m4a", "Driftwood", "Oda Rivers", "", 200_000))
        val vm = vm()
        withTimeout(5_000) { vm.state.first { it.recommended.isNotEmpty() && !it.loading } }
        vm.onMood(OnlineMood.CALM)
        val calm = withTimeout(5_000) { vm.state.first { it.results != null } }
        assertEquals(listOf("Slow Light"), calm.results!!.map { it.title })
        vm.refresh()
        assertEquals("coming back to the page keeps the mood", OnlineMood.CALM, vm.state.value.mood)
        vm.onMood(OnlineMood.CALM)
        assertEquals(null, vm.state.value.mood)
        assertEquals(null, vm.state.value.results)
        offline = true
        vm.onMood(OnlineMood.FOCUS)
        withTimeout(5_000) { vm.state.first { it.offline && !it.loading } }
        offline = false
        vm.retry()
        val focus = withTimeout(5_000) { vm.state.first { it.results != null } }
        assertEquals(OnlineMood.FOCUS, focus.mood)
        assertTrue("mood Focus" in asked)
        vm.onArtist("Mira Sol")
        val found = withTimeout(5_000) { vm.state.first { it.results?.firstOrNull()?.title == "Night Ferry" } }
        assertEquals(null, found.mood)
    }

    @Test fun withNothingPlayedPickedArtistsBringTheFirstSongs() = runBlocking {
        settings.setOnlineMixEnabled(true)
        val vm = vm()
        val s = withTimeout(5_000) { vm.state.first { it.artists != null } }
        assertEquals(listOf("Mira Sol", "Oda Rivers"), s.artists!!.map { it.name })
        withTimeout(5_000) { vm.state.first { !it.loading } }
        vm.toggleArtist("Oda Rivers"); vm.toggleArtist("Mira Sol"); vm.toggleArtist("Oda Rivers")
        vm.startWithArtists()
        val picks = withTimeout(5_000) { vm.state.first { it.recommended.isNotEmpty() } }
        assertEquals("Mira Sol", picks.because)
        assertTrue(picks.becausePicked)
        assertEquals(null, picks.artists)
        assertEquals("remembered", listOf("Mira Sol"), settings.settings.first().onlineArtists)
    }

    @Test fun withNoConnectionTheSongsStillOnThePhonePlay() = runBlocking {
        settings.setOnlineMixEnabled(true)
        offline = true
        val dir = java.io.File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "online-mix").apply { mkdirs() }
        val there = java.io.File(dir, "ccccccccccc.m4a").apply { writeText("x") }
        finished = listOf("ddddddddddd", "ccccccccccc").map { OnlineSongs.song(it, "file://${dir.invariantSeparatorsPath}/$it.m4a", "Song $it", "Oda Rivers", "", 200_000) }
        val vm = vm()
        val s = withTimeout(5_000) { vm.state.first { it.offline } }
        assertEquals("a song whose file is gone is not offered", listOf("Song ccccccccccc"), s.ready.map { it.title })
        vm.playReady(s.ready.single())
        withTimeout(5_000) { player.first { it.currentSong?.title == "Song ccccccccccc" } }
        withTimeout(5_000) { vm.state.first { !it.loading } }
        offline = false
        vm.retry()
        val back = withTimeout(5_000) { vm.state.first { it.recommended.isNotEmpty() } }
        assertEquals(false, back.offline)
        there.delete(); Unit
    }

    @Test fun aSongThatCannotPlaySaysSoAndLeavesTheQueue() = runBlocking {
        settings.setOnlineMixEnabled(true)
        outcome = { PrepareOutcome.Held("waiting for Wi-Fi") }
        val vm = vm()
        withTimeout(5_000) { vm.state.first { it.enabled == true } }
        vm.play(track("aaaaaaaaaaa", "Night Ferry"))
        val said = withTimeout(5_000) { vm.state.first { it.message != null } }
        assertEquals(R.string.online_needs_wifi, said.message)
        assertEquals("the song itself says it", "aaaaaaaaaaa", said.messageFor)
        assertEquals(null, player.value.currentSong)
    }
}
