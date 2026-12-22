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

/** Listen's online section with nothing in the library. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnlineHomeViewModelTest {
    private val settings = SettingsRepository(ApplicationProvider.getApplicationContext<Context>())
    private val player = MutableStateFlow(PlayerState())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var finished = emptyList<Song>()

    private fun track(id: String, title: String) = CatalogTrack(id, title, listOf("Mira Sol"), null, null, 200_000, CatalogKind.SONG, null, null)
    private val catalog = object : OnlineCatalog {
        override suspend fun searchSongs(query: String, limit: Int): CatalogResult<List<CatalogTrack>> {
            asked += "search $query"; return CatalogResult.Ok(listOf(track("aaaaaaaaaaa", "Night Ferry")))
        }
        override suspend fun radio(videoId: String, limit: Int): CatalogResult<List<CatalogTrack>> {
            asked += "radio $videoId"; return CatalogResult.Ok(listOf(track("bbbbbbbbbbb", "Harbour")))
        }
    }

    private inline fun <reified T> fake(crossinline answer: (String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, m, a -> answer(m.name, a ?: emptyArray()) } as T

    private val library = fake<LibraryRepository> { name, _ -> if (name == "observeSongCount") flowOf(0) else null }
    private val history = fake<PlaybackHistoryRepository> { name, _ -> if (name == "observeRecentlyPlayed") flowOf(emptyList<Song>()) else null }
    private val playback = fake<PlaybackController> { name, a ->
        when (name) {
            "getPlayerState" -> player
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
        override suspend fun warmUp() { warmed.value++ }
    }

    private fun vm() = OnlineHomeViewModel(settings, catalog, OnlineForYou(catalog), preparer, keeper, history, library, playback, queue)

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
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
        assertEquals(listOf("radio ccccccccccc"), asked.toList())
    }

    @Test fun aSongThatCannotPlaySaysSoAndLeavesTheQueue() = runBlocking {
        settings.setOnlineMixEnabled(true)
        outcome = { PrepareOutcome.Held("waiting for Wi-Fi") }
        val vm = vm()
        withTimeout(5_000) { vm.state.first { it.enabled == true } }
        vm.play(track("aaaaaaaaaaa", "Night Ferry"))
        assertEquals(R.string.online_needs_wifi, withTimeout(5_000) { vm.state.first { it.message != null } }.message)
        assertEquals(null, player.value.currentSong)
    }
}
