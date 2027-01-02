package com.harmony.feature.home

import android.content.Context
import android.net.ConnectivityManager
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.MixSource
import com.harmony.core.model.Song
import com.harmony.core.ui.network.InternetMonitor
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.library.repository.PlaybackHistoryRepository
import com.harmony.domain.online.ArtistMix
import com.harmony.domain.online.CandidatePreparer
import com.harmony.domain.online.CatalogArtist
import com.harmony.domain.online.CatalogFailure
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogResult
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.ListenedSong
import com.harmony.domain.online.LocalCopies
import com.harmony.domain.online.OnlineCatalog
import com.harmony.domain.online.OnlineForYou
import com.harmony.domain.online.OnlineMixCoordinator
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.playback.OnlineSongKeeper
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.PlaybackController
import com.harmony.domain.shuffle.SmartQueueManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A mood to pick songs by; [catalogName] is YouTube Music's name for it. */
enum class OnlineMood(@StringRes val label: Int, val catalogName: String) {
    CALM(R.string.online_mood_calm, "Chill"),
    FOCUS(R.string.online_mood_focus, "Focus"),
    ENERGY(R.string.online_mood_energy, "Energize"),
    HAPPY(R.string.online_mood_happy, "Feel good"),
    WORKOUT(R.string.online_mood_workout, "Workout"),
    SLEEP(R.string.online_mood_sleep, "Sleep"),
}

data class OnlineHomeState(
    /** Null until the setting is read: the page shows only its title. */
    val enabled: Boolean? = null,
    val query: String = "",
    /** The mood whose songs [results] are; null for a search. */
    val mood: OnlineMood? = null,
    /** What the search or the mood found; null while the recommendations are shown. */
    val results: List<CatalogTrack>? = null,
    val recommended: List<CatalogTrack> = emptyList(),
    /** The artist the recommendations start from. */
    val because: String? = null,
    /** Whether [because] was picked, not played. */
    val becausePicked: Boolean = false,
    /** For each artist started from, songs [recommended] had no room for. */
    val mixes: List<ArtistMix> = emptyList(),
    /** Online songs played to their end lately. */
    val again: List<CatalogTrack> = emptyList(),
    /** More songs that go with the artist finished most, and how many of theirs were. */
    val more: ArtistMix? = null,
    val moreFinished: Int = 0,
    val similarArtists: List<CatalogArtist> = emptyList(),
    /** Artists to pick from, when nothing was played or picked yet. */
    val artists: List<CatalogArtist>? = null,
    val picked: Set<String> = emptySet(),
    /** The last request found no connection, or one too slow to answer ([weak]): [ready] is what plays without one. */
    val offline: Boolean = false,
    val weak: Boolean = false,
    val ready: List<Song> = emptyList(),
    val loading: Boolean = false,
    /** The song being prepared to play. */
    val preparing: String? = null,
    @StringRes val message: Int? = null,
    /** The song [message] is about; null when it is about the page. */
    val messageFor: String? = null,
)

/**
 * The Online page: songs YouTube Music suggests from what was
 * listened to lately (or, before that, from artists picked here), a search, moods, and
 * playing any of them (which goes on as an online mix). With no connection,
 * the online songs still on the phone. Works with an empty library. Asks nothing online until online mixes are switched on.
 */
@HiltViewModel
class OnlineHomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val catalog: OnlineCatalog,
    private val forYou: OnlineForYou,
    private val preparer: CandidatePreparer,
    private val keeper: OnlineSongKeeper,
    private val history: PlaybackHistoryRepository,
    private val library: LibraryRepository,
    private val playback: PlaybackController,
    private val queueManager: SmartQueueManager,
    private val local: LocalCopies,
) : ViewModel() {
    private val _state = MutableStateFlow(OnlineHomeState())
    val state: StateFlow<OnlineHomeState> = _state.asStateFlow()
    private var asking: Job? = null
    private var playing: Job? = null
    /** Whose similar artists the page has: asked once for each. */
    private var similarTo: String? = null
    private val saved = SavedOnlinePage(context)
    private var retrying: Job? = null
    private var retries = 0
    /** The first of the songs got ready before anyone asked for them. */
    private var ahead: String? = null

    init {
        viewModelScope.launch {
            settings.settings.map { it.onlineMixEnabled }.distinctUntilChanged().collect { on ->
                if (!on) { asking?.cancel(); playing?.cancel(); retrying?.cancel() }
                _state.value = withContext(Dispatchers.IO) {
                    if (on) saved.read(OnlineHomeState(enabled = true)) else OnlineHomeState(enabled = false).also { saved.delete() }
                }
                similarTo = null
                if (on) {
                    refresh()
                    launch { preparer.warmUp() }
                }
            }
        }
        viewModelScope.launch {
            InternetMonitor.get(context).state.collect { if (it.ready && _state.value.offline) retry() }
        }
    }

    fun enable() { viewModelScope.launch { settings.setOnlineMixEnabled(true) } }

    /** The page is shown again: what was given up on is tried again too. */
    fun onShown() { retries = 0; refresh() }

    /** The same listening is answered from memory. */
    fun refresh() {
        val s = _state.value
        if (s.enabled != true || s.results != null || s.mood != null || asking?.isActive == true) return
        ask {
            val again = keeper.recentlyFinished().mapNotNull { song ->
                val id = OnlineSongs.keyOf(song.uri)?.let(OnlineSongs::videoIdOf) ?: return@mapNotNull null
                CatalogTrack(id, song.title, listOf(song.artist), song.album, null, song.durationMs, CatalogKind.SONG, null, null)
            }
            val online = again.map { ListenedSong(it.title, it.artist, it.videoId) }
            val local = history.observeRecentlyPlayed(HISTORY).first().map { ListenedSong(it.title, it.artist) }
            // In turns, online first: the two histories don't share a clock.
            val listened = (0 until maxOf(online.size, local.size)).flatMap { listOfNotNull(online.getOrNull(it), local.getOrNull(it)) }
            val picked = settings.settings.first().onlineArtists
            if (picked.isEmpty() && listened.none { it.title.isNotBlank() }) {
                if (_state.value.artists == null || _state.value.offline) {
                    val answer = catalog.topArtists()
                    settle(answer) { it.copy(artists = answer.valueOrNull()?.takeIf(List<CatalogArtist>::isNotEmpty)) }
                }
                return@ask
            }
            // Another few of the picked artists each day; what was played comes first.
            val today = Random(System.currentTimeMillis() / DAY_MS)
            val answer = forYou.recommend(listened + picked.shuffled(today).map { ListenedSong("", it) }) { first ->
                // Only on an empty page: a list someone may be about to tap doesn't change twice.
                if (_state.value.recommended.isEmpty()) _state.update { it.copy(recommended = first.tracks, because = first.because, artists = null) }
            }
            val picks = answer.valueOrNull()
            val finished = again.groupingBy { it.artist }.eachCount()
            val most = picks?.mixes?.maxByOrNull { finished[it.artist] ?: 0 }
            settle(answer) { st ->
                if (picks == null) st
                else st.copy(recommended = picks.tracks, because = picks.because, becausePicked = listened.none { it.artist == picks.because }, artists = null,
                    // The mix itself starts with its first song.
                    mixes = picks.mixes, again = again.take(AGAIN), more = most?.copy(tracks = most.tracks.drop(1).take(MORE)), moreFinished = finished[most?.artist] ?: 0)
            }
            if (picks == null) return@ask
            save()
            picks.tracks.firstOrNull()?.takeIf { it.videoId != ahead }?.let { first ->
                ahead = first.videoId
                // One after the other, and only the likeliest when data costs.
                val metered = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false
                viewModelScope.launch {
                    for (track in picks.tracks.take(if (metered) 1 else AHEAD)) if (phoneCopy(track) == null) preparer.prepareAhead(track)
                }
            }
            // Extra: when it can't be had, the page is complete without it.
            val like = most?.artist ?: return@ask
            if (similarTo == like) return@ask
            val similar = catalog.similarArtists(like).valueOrNull() ?: return@ask
            currentCoroutineContext().ensureActive()
            similarTo = like
            val known = (listened.map { it.artist } + picked).toSet()
            _state.update { st -> st.copy(similarArtists = similar.filter { it.name !in known }) }
            save()
        }
    }

    private suspend fun save() {
        val page = _state.value
        withContext(Dispatchers.IO) { saved.write(page) }
    }

    /** Shows what [answer] brought, or that there is no connection and what plays without one. */
    private suspend fun settle(answer: CatalogResult<*>, @StringRes message: Int? = answer.message(), change: (OnlineHomeState) -> OnlineHomeState) {
        // A catalog call can finish after the listener has started another search.
        currentCoroutineContext().ensureActive()
        when ((answer as? CatalogResult.Failed)?.failure) {
            CatalogFailure.Offline -> return goOffline()
            CatalogFailure.Timeout -> return goOffline(weak = true)
            else -> Unit
        }
        retrying?.cancel()
        retries = 0
        _state.update { change(it).copy(offline = false, weak = false, ready = emptyList(), message = message, messageFor = null) }
    }

    /** [weak]: the connection is there and doesn't answer, so the page stays, under what plays without one. */
    private suspend fun goOffline(weak: Boolean = false) {
        val ready = withContext(Dispatchers.IO) { keeper.recentlyFinished().filter { File(it.uri.removePrefix("file://")).isFile } }
        // Arm the timer before publishing the offline state. A weak connection may never
        // emit a connectivity change, so this timer can be the only way back to the radio.
        retrying?.cancel()
        retrying = RETRY_S.getOrNull(retries++)?.let { wait ->
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                delay(wait * 1_000L)
                if (_state.value.offline) retry()
            }
        }
        _state.update { it.copy(offline = true, weak = weak, ready = ready, message = null, messageFor = null) }
    }

    fun retry() = when {
        _state.value.mood != null -> askMood()
        _state.value.query.isBlank() -> refresh()
        else -> search()
    }

    /** Shows songs for [mood]; the same mood again goes back to the recommendations. */
    fun onMood(mood: OnlineMood) {
        if (_state.value.enabled != true) return
        asking?.cancel()
        val off = _state.value.mood == mood
        _state.update { it.copy(mood = if (off) null else mood, query = "", results = null, message = null) }
        if (off) refresh() else askMood()
    }

    private fun askMood() {
        val mood = _state.value.mood ?: return
        ask {
            // Another playlist each day.
            val answer = catalog.moodSongs(mood.catalogName, (System.currentTimeMillis() / DAY_MS).toInt())
            showFound(answer)
        }
    }

    private suspend fun showFound(answer: CatalogResult<List<CatalogTrack>>) {
        val found = answer.valueOrNull()?.filter { it.playable != false }?.distinctBy { it.videoId }
        settle(answer, answer.message() ?: R.string.online_nothing_found.takeIf { found.isNullOrEmpty() }) { it.copy(results = found) }
    }

    /** The songs of [name], as a search would find them. */
    fun onArtist(name: String) { onQuery(name); search() }

    fun playReady(song: Song) {
        val songs = _state.value.ready
        viewModelScope.launch { playback.setQueue(songs, songs.indexOf(song).coerceAtLeast(0), playWhenReady = true) }
    }

    fun toggleArtist(name: String) = _state.update { it.copy(picked = if (name in it.picked) it.picked - name else it.picked + name) }

    fun startWithArtists() {
        val names = _state.value.picked.toList()
        if (names.isEmpty()) return
        viewModelScope.launch {
            settings.setOnlineArtists(names)
            _state.update { it.copy(artists = null, picked = emptySet()) }
            refresh()
        }
    }

    fun onQuery(text: String) {
        // Never searches for a name half typed.
        retrying?.cancel()
        _state.update { it.copy(query = text, mood = null, results = if (text.isBlank()) null else it.results, message = null) }
        if (text.isBlank()) { asking?.cancel(); refresh() }
    }

    fun search() {
        val query = _state.value.query.trim()
        if (query.isEmpty() || _state.value.enabled != true) return
        asking?.cancel()
        ask {
            showFound(catalog.searchSongs(query, SEARCH_LIMIT))
        }
    }

    private fun ask(block: suspend () -> Unit) {
        val job = viewModelScope.launch {
            _state.update { it.copy(loading = true, message = null) }
            block()
        }
        asking = job
        // A replaced request must not end the newer one's progress.
        job.invokeOnCompletion { if (asking === job) _state.update { it.copy(loading = false) } }
    }

    private suspend fun phoneCopy(track: CatalogTrack): Song? = try {
        local.find(track)?.let { library.songById(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // A library rescan or a revoked file permission must not prevent server playback.
        null
    }

    /** Plays [track] as soon as it is prepared, then goes on with songs like it. Another tap takes its place. */
    fun play(track: CatalogTrack) {
        if (_state.value.preparing == track.videoId) return
        playing?.cancel()
        _state.update { it.copy(preparing = track.videoId, message = null) }
        playing = viewModelScope.launch {
            val localSong = phoneCopy(track)
            ensureActive()
            val song = localSong ?: run {
                val outcome = preparer.start(track)
                ensureActive()
                if ((outcome as? PrepareOutcome.Held)?.reason == NO_NETWORK) {
                    _state.update { it.copy(preparing = null) }
                    return@launch goOffline()
                }
                if (outcome !is PrepareOutcome.Ready) {
                    _state.update { it.copy(preparing = null, message = outcome.message(), messageFor = track.videoId) }
                    return@launch
                }
                val audio = outcome.audio
                OnlineSongs.song(
                    track.videoId, "file://" + audio.path, track.title, track.artist, track.album.orEmpty(), audio.durationMs, audio.sampleRateHz, audio.bitDepth,
                )
            }
            _state.update { it.copy(preparing = null, message = null, messageFor = null) }
            playback.setQueue(listOf(song), 0, playWhenReady = true)
            withTimeoutOrNull(START_TIMEOUT_MS) { playback.playerState.first { it.currentSong?.id == song.id } } ?: return@launch
            val configured = settings.settings.first().onlineMixSource
            val chosen = MixSource.entries.firstOrNull { it.name == configured } ?: MixSource.COMBINED
            // The song was picked online: its mix is too, and there is nothing to combine with an empty library.
            val source = if (chosen == MixSource.OFFLINE || library.observeSongCount().first() == 0) MixSource.ONLINE else chosen
            queueManager.startMix(source, selected = track)
        }
    }

    private fun CatalogResult<*>.message(): Int? = (this as? CatalogResult.Failed)?.let {
        if (it.failure == CatalogFailure.Offline || it.failure == CatalogFailure.Timeout) R.string.online_offline else R.string.online_unavailable
    }

    private fun PrepareOutcome.message(): Int? = when (this) {
        is PrepareOutcome.Ready -> null
        is PrepareOutcome.NotAvailable -> if (reason == OnlineMixCoordinator.MISSING_RECORDING_DETAIL) {
            R.string.online_missing_recording
        } else R.string.online_song_unavailable
        is PrepareOutcome.RejectedAudio -> R.string.online_song_unavailable
        is PrepareOutcome.Held -> when (reason) {
            "waiting for Wi-Fi" -> R.string.online_needs_wifi
            OnlineMixCoordinator.PAIR_SERVER_DETAIL -> R.string.online_pair_server
            OnlineMixCoordinator.CHOOSE_FOLDER_DETAIL -> R.string.online_choose_folder
            else -> R.string.online_try_later
        }
        is PrepareOutcome.TemporaryError -> if (reason == OnlineMixCoordinator.SERVER_OFFLINE_DETAIL) {
            R.string.online_server_offline
        } else R.string.online_try_later
        is PrepareOutcome.NotVerified -> R.string.online_try_later
    }

    private companion object {
        const val HISTORY = 10
        const val AGAIN = 9
        /** Songs whose first seconds are got ready with the page. */
        const val AHEAD = 3
        const val MORE = 10
        const val DAY_MS = 86_400_000L
        /** What the preparer answers with no connection. */
        const val NO_NETWORK = "no network"
        const val SEARCH_LIMIT = 20
        const val START_TIMEOUT_MS = 5_000L
        val RETRY_S = listOf(5, 10, 20, 40, 60)
    }
}
