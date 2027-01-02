package com.harmony.feature.home

import android.content.Context
import androidx.lifecycle.viewModelScope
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
import com.harmony.domain.online.LocalCopies
import com.harmony.domain.online.OnlineMixCoordinator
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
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
    private val main = StandardTestDispatcher()
    private val pages = mutableListOf<OnlineHomeViewModel>()
    private var holdCalm: CompletableDeferred<Unit>? = null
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
            asked += "mood $mood"
            if (mood == "Chill") holdCalm?.let { withContext(NonCancellable) { it.await() } }
            return if (offline) CatalogResult.Failed(CatalogFailure.Offline) else CatalogResult.Ok(listOf(track("eeeeeeeeeee", "Slow Light")))
        }
        override suspend fun radio(videoId: String, limit: Int): CatalogResult<List<CatalogTrack>> {
            if (offline) return CatalogResult.Failed(CatalogFailure.Offline)
            if (slow) return CatalogResult.Failed(CatalogFailure.Timeout)
            asked += "radio $videoId"; return CatalogResult.Ok(radio)
        }
    }

    private inline fun <reified T> fake(crossinline answer: (String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, a -> answer(m.name, a ?: emptyArray()) } as T

    private var phoneSong: Song? = null
    private val library = fake<LibraryRepository> { name, args -> when (name) {
        "observeSongCount" -> flowOf(if (phoneSong == null) 0 else 1)
        "songById" -> phoneSong?.takeIf { it.id == args[0] }
        else -> null
    } }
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
    private var outcome: suspend (CatalogTrack) -> PrepareOutcome = {
        PrepareOutcome.Ready(PreparedAudio("/cache/online-mix/${it.videoId}.m4a", "AAC", null, null, 200_000, 3_000_000, null))
    }

    private val warmed = MutableStateFlow(0)
    private val preparer = object : CandidatePreparer {
        override suspend fun prepare(track: CatalogTrack, onProgress: (Float?) -> Unit) = outcome(track)
        override suspend fun prepareAhead(track: CatalogTrack) { ahead += track.videoId }
        override suspend fun warmUp() { warmed.value++ }
    }

    private fun vm() = OnlineHomeViewModel(
        ApplicationProvider.getApplicationContext(), settings, catalog, OnlineForYou(catalog), preparer, keeper, history,
        library, playback, queue, LocalCopies { phoneSong?.id },
    ).also { pages += it }

    @Before fun setUp() {
        radio = listOf(track("bbbbbbbbbbb", "Harbour"))
        Dispatchers.setMain(main)
        runBlocking { settings.setOnlineArtists(emptyList()) }
    }
    @After fun tearDown() {
        pages.forEach { it.viewModelScope.cancel() }
        scope.cancel()
        main.scheduler.runCurrent()
        Dispatchers.resetMain()
    }

    // DataStore and the saved page use real IO. Serialize their callbacks on the same thread
    // as user actions, like Android's main looper. Only a test of the retry timer advances time.
    private suspend fun <T> awaitPage(block: suspend () -> T): T = withTimeout(5_000) {
        main.scheduler.runCurrent()
        val result = async(start = CoroutineStart.UNDISPATCHED) { block() }
        while (!result.isCompleted) {
            delay(1)
            main.scheduler.runCurrent()
        }
        result.await()
    }

    @Test fun offAsksNothing() = runBlocking {
        settings.setOnlineMixEnabled(false)
        val vm = vm()
        awaitPage { vm.state.first { it.enabled == false } }
        vm.onQuery("Mira"); vm.search(); vm.refresh()
        assertTrue(asked.isEmpty())
        assertEquals(0, warmed.value)
    }

    @Test fun withAnEmptyLibraryASearchedSongPlaysAndStartsAnOnlineMix() = runBlocking {
        settings.setOnlineMixEnabled(true)
        outcome = {
            PrepareOutcome.Ready(PreparedAudio("/cache/online-mix/${it.videoId}.0123456789abcdef.320.mp3", "MP3", null, null, 200_000, 8_000_000, "Python"))
        }
        val vm = vm()
        awaitPage { vm.state.first { it.enabled == true } }
        vm.onQuery("Mira"); vm.search()
        awaitPage { warmed.first { it == 1 } }
        val found = awaitPage { vm.state.first { it.results != null } }.results!!
        vm.play(found.single())
        val mix = awaitPage { queue.mix.first { it != null } }!!
        assertEquals("ytm:aaaaaaaaaaa", OnlineSongs.keyOf(player.value.currentSong!!.uri))
        assertEquals(320, player.value.currentSong!!.bitrateKbps)
        assertEquals(MixSource.ONLINE, mix.source)
    }

    @Test fun tappingAnotherTrackWinsEvenIfTheFirstReplyArrivesLast() = runBlocking {
        settings.setOnlineMixEnabled(true)
        val vm = vm()
        awaitPage { vm.state.first { it.enabled == true } }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = track("aaaaaaaaaaa", "First")
        val second = track("bbbbbbbbbbb", "Second")
        outcome = { t ->
            if (t == first) {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
            }
            PrepareOutcome.Ready(PreparedAudio("/cache/online-mix/${t.videoId}.0123456789abcdef.256.mp3",
                "MP3", null, null, 200_000, 6_400_000, "Python"))
        }
        vm.play(first)
        awaitPage { started.await() }
        vm.play(second)
        awaitPage { player.first { it.currentSong?.title == second.title } }
        release.complete(Unit)
        main.scheduler.runCurrent()
        assertEquals(listOf(second.title), player.value.queue.map { it.title })
        assertEquals(null, vm.state.value.preparing)
    }

    @Test fun aPhoneCopyPlaysWithoutContactingTheAudioServer() = runBlocking {
        settings.setOnlineMixEnabled(true)
        phoneSong = OnlineSongs.song("aaaaaaaaaaa", "content://media/audio/45", "Night Ferry", "Mira Sol", "", 200_000).copy(id = 45)
        outcome = { error("Unnecessary audio request") }
        val vm = vm()
        awaitPage { vm.state.first { it.enabled == true } }
        vm.play(track("aaaaaaaaaaa", "Night Ferry"))
        awaitPage { queue.mix.first { it != null } }
        assertEquals(phoneSong, player.value.currentSong)
    }

    @Test fun unpairedMissingAndUnavailableServersHaveDistinctMessages() = runBlocking {
        settings.setOnlineMixEnabled(true)
        val vm = vm()
        awaitPage { vm.state.first { it.enabled == true } }
        val failures = listOf(
            PrepareOutcome.Held(OnlineMixCoordinator.PAIR_SERVER_DETAIL) to R.string.online_pair_server,
            PrepareOutcome.NotAvailable(OnlineMixCoordinator.MISSING_RECORDING_DETAIL) to R.string.online_missing_recording,
            PrepareOutcome.TemporaryError(OnlineMixCoordinator.SERVER_OFFLINE_DETAIL) to R.string.online_server_offline,
        )
        for ((failure, message) in failures) {
            outcome = { failure }
            vm.play(track("aaaaaaaaaaa", "Night Ferry"))
            awaitPage { vm.state.first { it.message == message } }
            assertEquals(null, player.value.currentSong)
        }
    }

    @Test fun whatWasPlayedOnlineBringsRecommendations() = runBlocking {
        settings.setOnlineMixEnabled(true)
        finished = listOf(OnlineSongs.song("ccccccccccc", "file:///cache/online-mix/ccccccccccc.m4a", "Driftwood", "Oda Rivers", "", 200_000))
        val vm = vm()
        val s = awaitPage { vm.state.first { it.recommended.isNotEmpty() } }
        assertEquals(listOf("bbbbbbbbbbb"), s.recommended.map { it.videoId })
        assertEquals("Oda Rivers", s.because)
        assertEquals(listOf("radio ccccccccccc"), asked.toList())
    }

    @Test fun onWifiThreeSongsAreGotReadyInTurn() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val connectivity = context.getSystemService(android.net.ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        org.robolectric.Shadows.shadowOf(connectivity).setActiveNetworkInfo(org.robolectric.shadows.ShadowNetworkInfo.newInstance(
            android.net.NetworkInfo.DetailedState.CONNECTED, android.net.ConnectivityManager.TYPE_WIFI, 0, true, android.net.NetworkInfo.State.CONNECTED,
        ))
        settings.setOnlineMixEnabled(true)
        finished = listOf(OnlineSongs.song("ccccccccccc", "file:///cache/online-mix/ccccccccccc.m4a", "Driftwood", "Oda Rivers", "", 200_000))
        radio = (10..39).map { CatalogTrack("bbbbbbbbb$it", "Song $it", listOf("Artist $it"), null, null, 200_000, CatalogKind.SONG, null, null) }
        val vm = vm()
        val page = awaitPage { vm.state.first { it.recommended.isNotEmpty() && !it.loading } }
        assertEquals(page.recommended.take(3).map { it.videoId }, ahead.toList())
    }

    @Test fun thePageIsThereAtOnceNextTimeAndAWeakConnectionIsTriedAgain() = runBlocking {
        settings.setOnlineMixEnabled(true)
        finished = listOf(OnlineSongs.song("ccccccccccc", "file:///cache/online-mix/ccccccccccc.m4a", "Driftwood", "Oda Rivers", "", 200_000))
        radio = (10..39).map { CatalogTrack("bbbbbbbbb$it", "Song $it", listOf("Artist $it"), null, null, 200_000, CatalogKind.SONG, null, null) }
        val before = vm()
        val page = awaitPage { before.state.first { it.recommended.isNotEmpty() && it.similarArtists.isNotEmpty() && !it.loading } }
        assertEquals("the first song is got ready, once, and no other when data may cost", listOf("bbbbbbbbb10"), ahead.toList())
        slow = true
        radio = listOf(track("ddddddddddd", "Low Tide"))
        val after = vm()
        val weak = awaitPage { after.state.first { it.offline && !it.loading } }
        assertTrue(weak.weak)
        assertEquals(page.recommended, weak.recommended)
        assertEquals(page.because, weak.because)
        assertEquals(page.mixes, weak.mixes)
        assertEquals(page.similarArtists, weak.similarArtists)
        slow = false
        main.scheduler.advanceTimeBy(5_001)
        val back = awaitPage { after.state.first { !it.offline && !it.loading } }
        assertEquals(listOf("ddddddddddd"), back.recommended.map { it.videoId })
        settings.setOnlineMixEnabled(false)
        awaitPage { after.state.first { it.enabled == false } }
        assertEquals("switched off, nothing stays", OnlineHomeState(), SavedOnlinePage(ApplicationProvider.getApplicationContext()).read(OnlineHomeState()))
    }

    @Test fun eachSuccessfulRadioResetsTheNextRecoveryToFiveSeconds() = runBlocking {
        settings.setOnlineMixEnabled(true)
        finished = listOf(OnlineSongs.song("ccccccccccc", "file:///cache/online-mix/ccccccccccc.0123456789abcdef.256.mp3",
            "Driftwood", "Oda Rivers", "", 200_000))
        val vm = vm()
        awaitPage { vm.state.first { it.recommended.isNotEmpty() && !it.loading } }
        repeat(4) { i ->
            // A new seed needs a real catalog call. The same seed would reuse the last good radio.
            val id = "eeeeeeeeee$i"
            finished = listOf(OnlineSongs.song(id, "file:///cache/online-mix/$id.0123456789abcdef.256.mp3",
                "Next seed $i", "Oda Rivers", "", 200_000))
            slow = true
            vm.refresh()
            awaitPage { vm.state.first { it.offline && it.weak && !it.loading } }
            val replacement = track("dddddddddd$i", "After recovery $i")
            radio = listOf(replacement)
            slow = false
            main.scheduler.advanceTimeBy(4_999)
            assertTrue(vm.state.value.offline)
            main.scheduler.advanceTimeBy(2)
            val back = awaitPage { vm.state.first { !it.offline && !it.loading } }
            assertEquals(listOf(replacement), back.recommended)
        }
    }

    @Test fun whatWasFinishedMakesTheOtherSections() = runBlocking {
        settings.setOnlineMixEnabled(true)
        finished = listOf("Driftwood", "Low Tide").mapIndexed { i, t -> OnlineSongs.song("ccccccccc0$i", "file:///cache/online-mix/ccccccccc0$i.m4a", t, "Oda Rivers", "", 200_000) }
        radio = (10..39).map { CatalogTrack("bbbbbbbbb$it", "Song $it", listOf("Artist $it"), null, null, 200_000, CatalogKind.SONG, null, null) }
        val vm = vm()
        val s = awaitPage { vm.state.first { it.similarArtists.isNotEmpty() && !it.loading } }
        assertEquals(listOf("Driftwood", "Low Tide"), s.again.map { it.title })
        assertEquals(listOf("Oda Rivers"), s.mixes.map { it.artist })
        assertEquals("Oda Rivers", s.more!!.artist)
        assertEquals(2, s.moreFinished)
        assertEquals("the mix's first song starts the mix", s.mixes[0].tracks[1], s.more!!.tracks[0])
        assertEquals("not one already listened to", listOf("Ana Verde"), s.similarArtists.map { it.name })
        vm.refresh()
        awaitPage { vm.state.first { !it.loading } }
        assertEquals("similar artists are asked once", 1, asked.count { it.startsWith("like") })
    }

    @Test fun aMoodShowsItsSongsAndGoesBack() = runBlocking {
        settings.setOnlineMixEnabled(true)
        finished = listOf(OnlineSongs.song("ccccccccccc", "file:///cache/online-mix/ccccccccccc.m4a", "Driftwood", "Oda Rivers", "", 200_000))
        val vm = vm()
        awaitPage { vm.state.first { it.recommended.isNotEmpty() && !it.loading } }
        vm.onMood(OnlineMood.CALM)
        val calm = awaitPage { vm.state.first { it.results != null } }
        assertEquals(listOf("Slow Light"), calm.results!!.map { it.title })
        vm.refresh()
        assertEquals("coming back to the page keeps the mood", OnlineMood.CALM, vm.state.value.mood)
        vm.onMood(OnlineMood.CALM)
        assertEquals(null, vm.state.value.mood)
        assertEquals(null, vm.state.value.results)
        offline = true
        vm.onMood(OnlineMood.FOCUS)
        awaitPage { vm.state.first { it.offline && !it.loading } }
        offline = false
        vm.retry()
        val focus = awaitPage { vm.state.first { it.results != null } }
        assertEquals(OnlineMood.FOCUS, focus.mood)
        assertTrue("mood Focus" in asked)
        vm.onArtist("Mira Sol")
        val found = awaitPage { vm.state.first { it.results?.firstOrNull()?.title == "Night Ferry" } }
        assertEquals(null, found.mood)
    }

    @Test fun lateMoodResponseCannotReplaceANewerSearch() = runBlocking {
        settings.setOnlineMixEnabled(true)
        val vm = vm()
        awaitPage { vm.state.first { it.artists != null && !it.loading } }
        val release = CompletableDeferred<Unit>()
        holdCalm = release
        vm.onMood(OnlineMood.CALM)
        main.scheduler.runCurrent()
        assertTrue("mood Chill" in asked)
        vm.onArtist("Mira Sol")
        val found = awaitPage { vm.state.first { it.results != null && !it.loading } }
        assertEquals("Night Ferry", found.results!!.single().title)
        release.complete(Unit)
        main.scheduler.runCurrent()
        assertEquals(found, vm.state.value)
    }

    @Test fun withNothingPlayedPickedArtistsBringTheFirstSongs() = runBlocking {
        settings.setOnlineMixEnabled(true)
        val vm = vm()
        val s = awaitPage { vm.state.first { it.artists != null } }
        assertEquals(listOf("Mira Sol", "Oda Rivers"), s.artists!!.map { it.name })
        awaitPage { vm.state.first { !it.loading } }
        vm.toggleArtist("Oda Rivers"); vm.toggleArtist("Mira Sol"); vm.toggleArtist("Oda Rivers")
        vm.startWithArtists()
        val picks = awaitPage { vm.state.first { it.recommended.isNotEmpty() } }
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
        val s = awaitPage { vm.state.first { it.offline } }
        assertEquals("a song whose file is gone is not offered", listOf("Song ccccccccccc"), s.ready.map { it.title })
        vm.playReady(s.ready.single())
        awaitPage { player.first { it.currentSong?.title == "Song ccccccccccc" } }
        awaitPage { vm.state.first { !it.loading } }
        offline = false
        vm.retry()
        val back = awaitPage { vm.state.first { it.recommended.isNotEmpty() } }
        assertEquals(false, back.offline)
        there.delete(); Unit
    }

    @Test fun aSongThatCannotPlaySaysSoAndLeavesTheQueue() = runBlocking {
        settings.setOnlineMixEnabled(true)
        outcome = { PrepareOutcome.Held("waiting for Wi-Fi") }
        val vm = vm()
        awaitPage { vm.state.first { it.enabled == true } }
        vm.play(track("aaaaaaaaaaa", "Night Ferry"))
        val said = awaitPage { vm.state.first { it.message != null } }
        assertEquals(R.string.online_needs_wifi, said.message)
        assertEquals("the song itself says it", "aaaaaaaaaaa", said.messageFor)
        assertEquals(null, player.value.currentSong)
    }
}
