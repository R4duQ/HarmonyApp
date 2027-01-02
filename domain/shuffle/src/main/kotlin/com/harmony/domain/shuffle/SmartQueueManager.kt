package com.harmony.domain.shuffle

import com.harmony.core.common.crash.DiagnosticsLog
import com.harmony.core.model.MixSource
import com.harmony.core.model.MixState
import com.harmony.core.model.MoodFilter
import com.harmony.core.model.PlayerState
import com.harmony.core.model.QueueEntryInfo
import com.harmony.core.model.QueueOrigin
import com.harmony.core.model.QueuedDecision
import com.harmony.core.model.SessionEvent
import com.harmony.core.model.ShuffleBrainTelemetry
import com.harmony.core.model.ShuffleMode
import com.harmony.core.model.Song
import com.harmony.domain.library.discovery.TrackIdentity
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.library.repository.PlaybackHistoryRepository
import com.harmony.domain.online.MixSessionKey
import com.harmony.domain.online.OnlineMixFeed
import com.harmony.domain.online.progress
import com.harmony.domain.online.OnlineMixState
import com.harmony.domain.online.ReadyPick
import com.harmony.domain.online.SeedTrack
import com.harmony.domain.online.canDeliver
import com.harmony.domain.online.OnlineProgress
import com.harmony.domain.online.StopReason
import com.harmony.domain.playback.KeepStatus
import com.harmony.domain.playback.OnlineSongKeeper
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.PlayOutcome
import com.harmony.domain.playback.PlaybackController
import com.harmony.domain.shuffle.brain.MixRequest
import com.harmony.domain.shuffle.brain.QueuePlan
import com.harmony.domain.shuffle.brain.QueueRequest
import com.harmony.domain.shuffle.brain.ShuffleBrain
import com.harmony.domain.shuffle.brain.ShuffleBrainLog
import com.harmony.domain.shuffle.brain.ShuffleBrainLogFormatter
import com.harmony.domain.shuffle.model.JourneyState
import com.harmony.domain.shuffle.model.ShuffleConfig
import com.harmony.domain.shuffle.model.SmartShuffleStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * Orders the player's queue for every shuffle mode, with the [ShuffleBrain]
 * (the native SmartShuffleEngine and its Diagnostic Brain) choosing the
 * Smart Shuffle and Journey songs.
 *
 * **One order, played as shown.** ExoPlayer's own shuffle is never on (see
 * PlaybackConnection.setShuffleMode): RANDOM is a physical shuffle of the
 * upcoming songs done here, SMART and JOURNEY append the brain's picks, and
 * the player always plays the queue's linear order, the order the queue
 * screen shows.
 *
 * **The queue is stable.** Indices 0..current (what was played and what
 * plays) are never rewritten, so Previous always goes back to the exact
 * songs just heard. Moving around never rebuilds anything:
 *
 *  - a song ending, or Next (however early): the queue stays exactly as it
 *    is; when fewer than [REFILL_BELOW] songs are left ahead, a few picks
 *    are appended at the very end, up to [QUEUE_TARGET];
 *  - Previous: seekToPrevious into the history, nothing else;
 *  - a tap on a queued song: seekTo(index), nothing else (a song the brain
 *    didn't pick anchors the session vibe on it, without touching the queue).
 *
 * A fast skip still teaches the brain (S_t moves away from the skipped
 * song), so the NEXT batch appended at the end reflects it; the songs
 * already in the queue are never swapped out because of a skip.
 *
 * Only a NEW list (an album or playlist started, [PlayerState.queueGeneration])
 * hands over: the session anchors on the chosen song and Smart Shuffle
 * continues after it. Switching shuffle off puts the original running order
 * back.
 *
 * **Provenance, not positions** (Universal Queue, stage 5). Every entry says
 * where it came from ([PlayerState.entries]): the list started, the user
 * (Play next, Add to queue), Smart Shuffle. What the user queued, and any
 * song the user moved (a pick included), is protected wherever it sits:
 * shuffle never removes it, never reorders it, never replaces it. Only the
 * free entries (list songs and picks nobody touched) are shuffled, dropped or
 * re-ranked. The song playing and the history are never rewritten.
 *
 * **Re-entrancy.** The manager's own queue writes change the player state,
 * which this manager listens to. While a write is in progress
 * ([isMutatingQueue]) those changes are not acted on; once it ends, the
 * latest state is looked at once.
 *
 * **Mix din piesa asta** ([startMix], [stopMix]). A radio from the song
 * playing, built from the local library only (it works in airplane mode).
 * It runs as Smart Shuffle with one difference: every batch comes from the
 * brain's mix ([ShuffleBrain.mix]), which keeps the seed song as the
 * session's landmark. Everything else is Smart Shuffle's: the rolling
 * top-up ([REFILL_BELOW], [QUEUE_TARGET]), the protected head, the user's
 * entries kept where they are, feedback that changes only the batches still
 * to come. Starting a new list, choosing another shuffle mode or a journey
 * ends the mix.
 *
 * **Online mixes** ([preferredMixSource] ONLINE or COMBINED, off by
 * default). The mix also asks [online] for recommendations from YouTube
 * Music, each played from the library when it has the recording or from a
 * file prepared through Mornye. They only ever join the queue as new
 * automatic entries at its end (never moving, replacing or removing
 * anything), and only those of the mix running: each start of a mix has its
 * own [MixSessionKey], and picks of another one are never taken. While an
 * online mix runs the lookahead is shorter ([ONLINE_QUEUE_TARGET]), so a
 * prepared recommendation is heard within a few songs. COMBINED: about one
 * song in three is online. ONLINE: online songs only, each joining the queue
 * the moment it is ready (from the library when it has the recording); if
 * the song playing ends before the next one is ready, it starts as soon as it
 * is. The library fills in only when nothing online can come ([onlineCanDeliver]:
 * the song was not found, the network failed, every recommendation was turned
 * down or waits for Wi-Fi).
 *
 * **Telemetry.** [telemetry] carries S_t, the last audit and the reason for
 * every upcoming pick, for ShuffleBrainDebugOverlay; each queue update is
 * also written to Logcat as a table (tag SHUFFLE_BRAIN).
 */
@Singleton
class SmartQueueManager @Inject constructor(
    private val playback: PlaybackController,
    private val brain: ShuffleBrain,
    private val library: LibraryRepository,
    private val history: PlaybackHistoryRepository,
    private val brainLog: ShuffleBrainLog,
    private val online: OnlineMixFeed,
    private val keeper: OnlineSongKeeper = OnlineSongKeeper.NONE,
) {
    private val _config = MutableStateFlow(ShuffleConfig())
    val config: StateFlow<ShuffleConfig> = _config

    private val _journey = MutableStateFlow<JourneyState?>(null)
    val journey: StateFlow<JourneyState?> = _journey

    /** Which mood the current journey is heading toward, if any: UI only, for chip highlighting. */
    private val _journeyMood = MutableStateFlow<MoodFilter?>(null)
    val journeyMood: StateFlow<MoodFilter?> = _journeyMood

    private val _mix = MutableStateFlow<MixState?>(null)

    /** The running "Mix din piesa asta", or null. */
    val mix: StateFlow<MixState?> = _mix.asStateFlow()

    /** The online side of the running mix: the seed's identification and each recommendation's stage. */
    val onlineMix: StateFlow<OnlineMixState> get() = online.state

    /** Whether a mix can be started (the native engine is loaded). */
    val mixAvailable: Boolean get() = brain.available

    /** The shuffle mode before the mix started: [stopMix] goes back to it. */
    @Volatile private var modeBeforeMix: ShuffleMode? = null

    /**
     * Where a mix started now draws from (Settings: OFFLINE unless online
     * mixes are switched on). A mix already running keeps its own source.
     */
    @Volatile var preferredMixSource: MixSource = MixSource.OFFLINE

    /** Settings: an online song played to the end [AUTO_KEEP_AFTER] times is kept by itself. */
    @Volatile var autoKeep: Boolean = false

    /** By video id: the online songs being kept, kept, or not (the queue sheet's Keep buttons). */
    val keepStatus: StateFlow<Map<String, KeepStatus>> get() = keeper.status

    /** Counts the starts of a mix, so each has its own [MixSessionKey]. */
    private val mixGeneration = AtomicLong(0L)

    /** The online picks in the queue: song id → YouTube video id (for the skip feedback). */
    private val onlinePicks = ConcurrentHashMap<Long, String>()

    private val _telemetry = MutableStateFlow(ShuffleBrainTelemetry(engineAvailable = brain.available))

    /** S_t, the last self-audit and why each upcoming song was picked. */
    val telemetry: StateFlow<ShuffleBrainTelemetry> = _telemetry.asStateFlow()

    private val _debugOverlayVisible = MutableStateFlow(false)

    /** Whether ShuffleBrainDebugOverlay is open over the player (a developer view; not persisted). */
    val debugOverlayVisible: StateFlow<Boolean> = _debugOverlayVisible.asStateFlow()

    fun setDebugOverlayVisible(visible: Boolean) {
        _debugOverlayVisible.value = visible
    }

    /** Serializes brain calls and queue writes, so a burst of events can't double-append. Not reentrant. */
    private val mutex = Mutex()
    @Volatile private var managerScope: CoroutineScope? = null
    @Volatile private var configRefreshJob: Job? = null
    private val random = Random(System.nanoTime())

    /**
     * The re-entrancy guard: depth of queue writes this manager has in
     * progress. Thread-safe so cross-dispatcher callers cannot race.
     */
    private val mutationDepth = AtomicInteger(0)

    /**
     * A song of the phone's library. A computer's song in the queue (Universal
     * Queue, stage 6, a negative id) has no analysis here: the brain neither
     * hears of it nor anchors on it.
     */
    private fun inLibrary(songId: Long): Boolean = songId >= 0

    /**
     * Whether "Mix from this song" can start from [song]: a library song, or
     * a song an online mix prepared (not a computer's song).
     */
    fun canMixFrom(song: Song): Boolean = inLibrary(song.id) || OnlineSongs.isOnline(song)

    /** Whether [songId] was put in the current queue by this manager (a Smart Shuffle pick). */
    fun isPick(songId: Long): Boolean = songId in generated

    /** True while this manager is writing the queue; its own changes are not reacted to. */
    val isMutatingQueue: Boolean get() = mutationDepth.get() > 0

    /**
     * Ids of the songs this manager put into the CURRENT queue: the only ones
     * a re-rank may replace. Cleared when the user starts a new list and pruned
     * to songs still present in the active queue.
     */
    private val generated: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    /** Recent picks across queues, so a new batch doesn't repeat them (bounded by [SESSION_MEMORY]). */
    private val sessionPicks = ArrayDeque<Long>()

    /** Why each song this manager queued was picked, by song id (bounded). */
    private val decisions: MutableMap<Long, QueuedDecision> = Collections.synchronizedMap(
        object : LinkedHashMap<Long, QueuedDecision>(64, 0.75f, false) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, QueuedDecision>?) = size > 200
        },
    )

    /** The pending re-rank (new Smart Shuffle settings, or the Regenerate button). */
    @Volatile private var reRankJob: Job? = null

    @Volatile private var journeyAnchorSongId: Long? = null

    /**
     * The queue exactly as the user chose it, captured before shuffling
     * changed the upcoming part, so switching shuffle OFF can put the
     * original running order back.
     */
    @Volatile private var preShuffleQueue: List<Song>? = null

    /** Shuffle mode as of the previous signal (null before the first). */
    @Volatile private var lastShuffleMode: ShuffleMode? = null

    /** Queue generation as of the previous signal (null before the first: that one is the baseline). */
    @Volatile private var lastGeneration: Int? = null

    /** Last song reported to the brain as started, so each start is counted once. */
    @Volatile private var lastStartedSongId: Long? = null

    /** For the swipe boost: the Play next run as of the previous signal. */
    @Volatile private var lastPlayNextSongId: Long? = null
    @Volatile private var lastPlayNextCount = 0

    private inline fun <T> runSuspendCatching(block: () -> T): Result<T> =
        runCatching(block).onFailure { if (it is CancellationException) throw it }

    private fun pruneGenerated(queue: List<Song>) {
        if (generated.size <= QUEUE_TARGET * 4) return
        val liveIds = queue.mapTo(HashSet(queue.size)) { it.id }
        generated.retainAll(liveIds)
    }

    private data class QueueSignal(
        val mode: ShuffleMode,
        val index: Int,
        val size: Int,
        val currentSongId: Long?,
        val playNextCount: Int,
        val generation: Int,
    )

    private fun PlayerState.toSignal() =
        QueueSignal(shuffleMode, queueIndex, queue.size, currentSong?.id, playNextCount, queueGeneration)

    /**
     * Where each song of the queue came from. From the player when it says
     * (it always does in the app); otherwise guessed as before provenance:
     * the Play next run is the user's, this manager's picks are automatic.
     */
    private fun PlayerState.infos(): List<QueueEntryInfo> =
        if (entries.size == queue.size) entries else queue.mapIndexed { i, song ->
            val origin = when {
                i in (queueIndex + 1)..(queueIndex + playNextCount) -> QueueOrigin.MANUAL
                song.id in generated -> QueueOrigin.AUTO
                else -> QueueOrigin.LIST
            }
            QueueEntryInfo(-1L - i, origin)
        }

    /**
     * The runs of free list songs after the song playing (what a Smart Shuffle
     * start makes way for), last first so each removal leaves the positions of
     * the others true. The user's songs, moved songs and picks stay.
     */
    private fun PlayerState.freeListRuns(): List<IntRange> {
        val infos = infos()
        val runs = mutableListOf<IntRange>()
        var start = -1
        for (i in (queueIndex + 1).coerceAtLeast(0)..queue.size) {
            val free = i < queue.size && infos[i].origin == QueueOrigin.LIST && !infos[i].isProtected
            if (free && start < 0) start = i
            if (!free && start >= 0) { runs += start until i; start = -1 }
        }
        return runs.asReversed()
    }

    private suspend fun removeRuns(runs: List<IntRange>) {
        for (run in runs) playback.removeQueueRange(run.first, run.last + 1)
    }

    /**
     * The songs from [from] on, the free ones shuffled among their own places
     * and the protected ones (the user's, the moved) left exactly where they are.
     */
    private fun PlayerState.shuffledInPlace(from: Int): List<Song> {
        val infos = infos()
        val range = from until queue.size
        val free = range.filter { !infos[it].isProtected }
        val order = free.map { queue[it] }.shuffled(random).iterator()
        return range.map { i -> if (infos[i].isProtected) queue[i] else order.next() }
    }

    fun start(scope: CoroutineScope) {
        managerScope = scope
        scope.launch {
            mutex.withLock {
                runSuspendCatching {
                    brain.prepare()
                    brain.applyConfig(_config.value)
                }
            }
            publish(lastEvent = SessionEvent.NONE)
        }
        scope.launch {
            playback.playerState
                .map { it.toSignal() }
                .distinctUntilChanged()
                .collect { signal ->
                    // Our own writes: looked at once, when they are done (see mutateQueue).
                    if (isMutatingQueue) {
                        publishUpcoming()
                        return@collect
                    }
                    react(signal)
                }
        }
        scope.launch {
            playback.playOutcomes.collect { onPlayOutcome(it) }
        }
        scope.launch {
            _config.collect { config -> mutex.withLock { runSuspendCatching { brain.applyConfig(config) } } }
        }
        scope.launch {
            // A Bluetooth/notification shuffle button: the same as the app's own.
            playback.externalShuffleRequests.collect { toggleShuffle() }
        }
        scope.launch {
            // An online pick became ready: it joins the end of the queue (see onOnlineReady).
            online.readyChanged.collect { onOnlineReady(it) }
        }
        scope.launch {
            // A failed radio or a shared provider wait emits no ready pick.
            // The current song may end before the next playback signal.
            online.state.map { feed ->
                val stopped = feed.progress() as? OnlineProgress.Stopped
                feed.session?.takeIf {
                    feed.source == MixSource.ONLINE && stopped != null &&
                        (stopped.reason != StopReason.NONE_LEFT || feed.radioExhausted)
                }
            }.distinctUntilChanged().collect { key ->
                if (key == null || isMutatingQueue) return@collect
                val mix = _mix.value ?: return@collect
                if (sessionKey(mix) != key || mix.source != MixSource.ONLINE) return@collect
                val state = playback.playerState.value
                maybeTopUp(ShuffleMode.SMART, state.queueIndex, state.queue.size, waitingSession = key)
            }
        }
    }

    /** Everything a change of the player's state can call for, in order. */
    private suspend fun react(signal: QueueSignal) {
        endJourneyIfUserNavigatedAway(signal.currentSongId)
        onModeTransition(signal)
        handOverOnNewQueue(signal)
        boostOnSwipe(signal)
        noteTrackStarted(signal.currentSongId)
        val mode = playback.playerState.value.shuffleMode
        if (mode == ShuffleMode.SMART || mode == ShuffleMode.JOURNEY) {
            maybeTopUp(mode, signal.index, signal.size)
        }
        publishUpcoming()
    }

    /**
     * Runs one of this manager's queue writes with the re-entrancy guard up:
     * the state changes it causes are not reacted to while it runs, and the
     * resulting state is looked at once afterwards (launched, so it never
     * runs inside a caller's [mutex]).
     */
    private suspend fun <T> mutateQueue(block: suspend () -> T): T {
        mutationDepth.incrementAndGet()
        try {
            return block()
        } finally {
            if (mutationDepth.decrementAndGet() == 0) {
                managerScope?.launch { if (!isMutatingQueue) react(playback.playerState.value.toSignal()) }
            }
        }
    }

    /** A queue write from outside the [mutex]. */
    private suspend fun writeQueue(block: suspend () -> Unit) = mutex.withLock { mutateQueue(block) }

    // -- Transport (PlayerViewModel's buttons and the queue sheet) ------------------------

    /** Next: a seek, never a queue change (a fast skip only teaches the brain, see [onPlayOutcome]). */
    fun skipToNext() = playback.skipToNext()

    /** Previous: back into the history (or to the start of the song), never a queue change. */
    fun skipToPrevious() = playback.skipToPrevious()

    /**
     * A tap on a song in the queue: a seek to it, nothing else. A song the
     * brain didn't pick (one the user queued, or one of the original list)
     * anchors the session vibe on it; the queue itself is not touched.
     */
    fun playQueueItem(index: Int) {
        val state = playback.playerState.value
        val target = state.queue.getOrNull(index) ?: return
        if (index == state.queueIndex) {
            playback.seekTo(0)
            return
        }
        playback.skipToQueueItem(index)
        if (state.shuffleMode == ShuffleMode.SMART && target.id !in generated && inLibrary(target.id)) {
            val scope = managerScope ?: return
            scope.launch {
                val event = mutex.withLock { runSuspendCatching { brain.onManualSelect(target.id) }.getOrDefault(SessionEvent.NONE) }
                publish(lastEvent = event)
            }
        }
    }

    // -- Keeping online songs ------------------------------------------------------------

    /**
     * Keeps [songs] (the online ones; others are ignored) in the library, one
     * after another, in the background. Each song kept is then played from
     * the library wherever it waits in the queue: same place, same audio,
     * and from now on it is analysed and counted like any library song. The
     * song playing goes on from its file and is not touched.
     */
    fun keep(songs: List<Song>) {
        val scope = managerScope ?: return
        val online = songs.filter(OnlineSongs::isOnline).distinctBy { it.id }
        if (online.isEmpty()) return
        scope.launch {
            for (song in online) {
                val kept = runSuspendCatching { keeper.keep(song) }.getOrNull() ?: continue
                playFromLibrary(song, kept)
            }
        }
    }

    /** Every online song of the queue (played or still to come), for "Keep all". */
    fun keepAllOnline() = keep(playback.playerState.value.queue)

    /** Retries the online side of the active mix right away (restarting if the seed or radio ran dry). */
    fun retryOnlineMix() {
        val current = _mix.value ?: return
        if (current.source == MixSource.OFFLINE) return
        val progress = online.state.value.progress()
        val restartNeeded = progress is OnlineProgress.Stopped && (
            progress.reason == StopReason.NOT_FOUND ||
                progress.reason == StopReason.NO_CONNECTION ||
                progress.reason == StopReason.CATALOG_ERROR ||
                progress.reason == StopReason.NONE_LEFT
            )
        if (restartNeeded) {
            startMix(current.source)
        } else {
            online.retryNow()
        }
    }

    /** Drops one upcoming/preparing online candidate without banning its artist. */
    fun dropOnlineCandidate(videoId: String) {
        val current = _mix.value ?: return
        if (current.source == MixSource.OFFLINE) return
        online.dropCandidate(sessionKey(current), videoId)
    }

    /** The upcoming entries of [online] become the library's [kept], in place, with what they were. */
    private suspend fun playFromLibrary(online: Song, kept: Song) = writeQueue {
        val state = playback.playerState.value
        val infos = state.infos()
        for (i in state.queue.indices.reversed()) {
            if (i <= state.queueIndex) break
            if (state.queue[i].id == online.id) playback.replaceQueueRange(i, i + 1, listOf(kept), infos[i].origin)
        }
        pruneGenerated(state.queue)
        if (online.id in generated) generated += kept.id
        decisions[online.id]?.let { decisions[kept.id] = it }
        onlinePicks[online.id]?.let { onlinePicks[kept.id] = it }
    }

    /** An online song played to its end: counted, and kept by itself the second time when [autoKeep] is on. */
    private suspend fun noteFinished(songId: Long) {
        val song = playback.playerState.value.queue.firstOrNull { it.id == songId }?.takeIf(OnlineSongs::isOnline) ?: return
        val times = runSuspendCatching { keeper.finished(song) }.getOrDefault(0)
        if (autoKeep && times >= AUTO_KEEP_AFTER) {
            DiagnosticsLog.line("KEEP", "auto keep song=${song.id} plays=$times")
            keep(listOf(song))
        }
    }

    // -- Feedback -----------------------------------------------------------------------

    /**
     * A song was left. Past half: S_t moves toward it. Under 20% (a fast
     * skip): S_t is pushed away. Either way only the brain learns: the queue
     * is not touched, and the next batch appended at the end follows the new
     * S_t. Stepping back teaches nothing.
     */
    private suspend fun onPlayOutcome(outcome: PlayOutcome) {
        if (outcome.movedBackward) return
        val mix = _mix.value
        val videoId = onlinePicks[outcome.songId]
        if (outcome.songId < 0 && outcome.fraction >= FINISHED_FRACTION) noteFinished(outcome.songId)
        if (mix != null && videoId != null && outcome.fraction < FAST_SKIP_FRACTION) online.onFastSkip(sessionKey(mix), videoId)
        val event = mutex.withLock {
            runSuspendCatching {
                brain.onPlaybackOutcome(
                    songId = outcome.songId,
                    fraction = outcome.fraction,
                    atMillis = outcome.atMillis,
                    shufflePick = outcome.songId in generated,
                )
            }.getOrDefault(SessionEvent.NONE)
        }
        publish(lastEvent = event)
    }

    /**
     * Runs a re-rank the user asked for (the Smart Shuffle settings or the
     * Regenerate button; never moving around the queue), once at a time.
     * A re-rank scheduled before the user started a new list is dropped.
     */
    private fun scheduleReRank() {
        val scope = managerScope ?: return
        val generation = playback.playerState.value.queueGeneration
        reRankJob?.cancel()
        reRankJob = scope.launch {
            if (playback.playerState.value.queueGeneration != generation) return@launch
            reRankTail()
        }
    }

    /**
     * Replaces the free picks after the protected head with a new brain batch,
     * in one replaceMediaItems. The protected head: the song playing, the next
     * one (loaded for gapless/crossfade) and the whole Play next run. Every
     * other song that isn't a free pick (the user's, a pick the user moved, a
     * list song) is kept, in its order, in front of the new picks.
     */
    private suspend fun reRankTail() = mutex.withLock {
        val state = playback.playerState.value
        if (state.shuffleMode != ShuffleMode.SMART) return@withLock
        val current = state.currentSong ?: return@withLock
        val index = state.queueIndex
        val infos = state.infos()
        // The next song stays (it may be loading for a crossfade), except in an ONLINE mix that
        // can deliver: there only online songs follow, the user's own entries kept.
        val onlineOnly = _mix.value?.source == MixSource.ONLINE && onlineCanDeliver()
        val keepNext = if (onlineOnly) state.playNextCount else maxOf(1, state.playNextCount)
        val from = (index + 1 + keepNext).coerceAtMost(state.queue.size)
        val tail = (from until state.queue.size)
        val freePick = { i: Int -> infos[i].origin == QueueOrigin.AUTO && !infos[i].isProtected }
        val replaced = tail.filter(freePick).map { state.queue[it].id }
        if (replaced.isEmpty()) return@withLock
        val kept = tail.filterNot(freePick).map { state.queue[it] }
        val prefixIds = state.queue.subList(index + 1, from).map { it.id } + kept.map { it.id }
        val need = (queueTarget() - prefixIds.size).coerceAtLeast(0)
        val exclude = buildExcludeSet(state.queue.subList(0, from).map { it.id } + kept.map { it.id }).toMutableSet()
        val (picks, plan) = pickSongs(current, prefixIds, need, exclude, replacedTail = emptyList())
        // Re-read live queue state after suspending in buildExcludeSet/pickSongs so stale indices
        // never overwrite the playing song, a shifted next track, or newly added user entries.
        val live = playback.playerState.value
        if (live.shuffleMode != ShuffleMode.SMART || live.queueGeneration != state.queueGeneration || live.currentSong == null || live.queueIndex < 0) return@withLock
        val liveInfos = live.infos()
        val liveOnlineOnly = _mix.value?.source == MixSource.ONLINE && onlineCanDeliver()
        val liveKeepNext = if (liveOnlineOnly) live.playNextCount else maxOf(1, live.playNextCount)
        val liveFrom = (live.queueIndex + 1 + liveKeepNext).coerceAtMost(live.queue.size)
        val liveTail = (liveFrom until live.queue.size)
        val liveFreePick = { i: Int -> liveInfos[i].origin == QueueOrigin.AUTO && !liveInfos[i].isProtected }
        val liveReplaced = liveTail.filter(liveFreePick).map { live.queue[it].id }
        if (liveReplaced.isEmpty()) return@withLock
        val liveKept = liveTail.filterNot(liveFreePick).map { live.queue[it] }
        val retainedIds = live.queue.subList(0, liveFrom).mapTo(HashSet()) { it.id }.apply {
            liveKept.forEach { add(it.id) }
        }
        val finalPicks = picks.filterNot { it.id in retainedIds }
        liveReplaced.forEach(generated::remove)
        pruneGenerated(live.queue)
        finalPicks.forEach { generated.add(it.id) }
        mutateQueue { playback.replaceQueueRange(liveFrom, live.queue.size, liveKept + finalPicks, QueueOrigin.AUTO) }
        publish(lastEvent = null, plan = plan)
        brainLog.write(ShuffleBrainLogFormatter.format(_telemetry.value, "refresh"))
    }

    /**
     * The swipe boost: a song swiped in as Play next under Smart Shuffle is
     * an explicit choice, so S_t anchors on it. The songs already queued stay
     * as they are; the next batch appended at the end follows the new S_t.
     */
    private suspend fun boostOnSwipe(signal: QueueSignal) {
        val grew = signal.currentSongId != null &&
            signal.currentSongId == lastPlayNextSongId &&
            signal.playNextCount > lastPlayNextCount
        lastPlayNextSongId = signal.currentSongId
        lastPlayNextCount = signal.playNextCount
        if (!grew || signal.mode != ShuffleMode.SMART) return
        val state = playback.playerState.value
        val newest = state.queue.getOrNull(state.queueIndex + signal.playNextCount)?.takeIf { inLibrary(it.id) } ?: return
        val event = mutex.withLock { runSuspendCatching { brain.onManualSelect(newest.id) }.getOrDefault(SessionEvent.NONE) }
        publish(lastEvent = event)
    }

    /** Each newly started song goes to the brain once (Markov habits, S_t seeding). */
    private suspend fun noteTrackStarted(currentSongId: Long?) {
        if (currentSongId == null || currentSongId == lastStartedSongId) return
        lastStartedSongId = currentSongId
        if (!inLibrary(currentSongId)) return
        val event = mutex.withLock { runSuspendCatching { brain.onTrackStarted(currentSongId) }.getOrDefault(SessionEvent.NONE) }
        if (event != SessionEvent.NONE) publish(lastEvent = event)
    }

    // -- A new list -------------------------------------------------------------------------

    /**
     * The user started a new list (the queue generation moved; the songs the
     * user had queued came along, right after the chosen one). In Smart
     * Shuffle the session anchors on the chosen song and the list's own songs
     * after it make way for the brain's picks; in RANDOM the list is shuffled
     * physically, the chosen song first. The user's songs stay either way.
     * Nothing else (next, previous, a tap in the queue) ever gets here.
     */
    private suspend fun handOverOnNewQueue(signal: QueueSignal) {
        val previous = lastGeneration
        lastGeneration = signal.generation
        if (previous == null || previous == signal.generation) return
        // The picks belonged to the old queue, and so did a mix.
        generated.clear()
        reRankJob?.cancel()
        endMix()
        val state = playback.playerState.value
        when (state.shuffleMode) {
            ShuffleMode.OFF -> preShuffleQueue = null
            ShuffleMode.RANDOM -> {
                preShuffleQueue = state.queue
                shuffleNewList(state)
            }
            ShuffleMode.SMART, ShuffleMode.JOURNEY -> {
                if (state.shuffleMode == ShuffleMode.JOURNEY) finishJourney()
                preShuffleQueue = state.queue
                val id = state.currentSong?.id?.takeIf(::inLibrary) ?: return
                // The manual pick boost: S_t = normalize(0.85 v + 0.15 S_t-1).
                val event = mutex.withLock { runSuspendCatching { brain.onManualSelect(id) }.getOrDefault(SessionEvent.NONE) }
                publish(lastEvent = event)
                mutex.withLock {
                    val live = playback.playerState.value
                    if (live.queueGeneration == signal.generation &&
                        (live.shuffleMode == ShuffleMode.SMART || live.shuffleMode == ShuffleMode.JOURNEY)
                    ) {
                        val runs = live.freeListRuns()
                        if (runs.isNotEmpty()) mutateQueue { removeRuns(runs) }
                    }
                }
            }
        }
    }

    /**
     * RANDOM, new list: the chosen song, the songs the user had queued (in
     * their order), then every other song of the list in a random order.
     */
    private suspend fun shuffleNewList(state: PlayerState) {
        val index = state.queueIndex
        if (index < 0 || state.queue.size < 2) return
        val infos = state.infos()
        val queued = state.queue.filterIndexed { i, _ -> i > index && infos[i].isProtected }
        // A fresh list has no history: the songs before the chosen one join the shuffle.
        val free = state.queue.filterIndexed { i, _ -> i != index && !(i > index && infos[i].isProtected) }
        writeQueue {
            if (index > 0) playback.removeQueueRange(0, index)
            playback.replaceQueueRange(1, Int.MAX_VALUE, queued + free.shuffled(random), QueueOrigin.LIST)
        }
    }

    /** Ends a running journey the moment the user plays something that isn't part of it. */
    private fun endJourneyIfUserNavigatedAway(currentSongId: Long?) {
        if (_journey.value == null || currentSongId == null) return
        val belongsToJourney = currentSongId == journeyAnchorSongId || currentSongId in generated
        if (!belongsToJourney) finishJourney()
    }

    // -- Mode changes ---------------------------------------------------------------------

    /**
     * Shuffle mode transitions that rewrite the upcoming songs (never the
     * song playing or the history):
     *
     *  - leaving Smart Shuffle/Journey or RANDOM for OFF: the original running
     *    order comes back;
     *  - Smart Shuffle/Journey to RANDOM: the original songs come back, shuffled;
     *  - OFF to RANDOM: the upcoming songs are shuffled in place.
     *
     * Turning Smart Shuffle on is [onShuffleActivated] (called by [chooseShuffleMode]).
     */
    private suspend fun onModeTransition(signal: QueueSignal) {
        val mode = playback.playerState.value.shuffleMode
        val previous = lastShuffleMode
        lastShuffleMode = mode
        if (previous == null || previous == mode) {
            if (previous == null && mode == ShuffleMode.OFF) preShuffleQueue = null
            return
        }
        val wasSmart = previous == ShuffleMode.SMART || previous == ShuffleMode.JOURNEY
        val isSmart = mode == ShuffleMode.SMART || mode == ShuffleMode.JOURNEY
        // A mix lives in Smart Shuffle: any other mode ends it.
        if (mode != ShuffleMode.SMART) endMix()
        if (wasSmart && !isSmart) {
            // The session ends with Smart Shuffle; habits stay.
            reRankJob?.cancel()
            mutex.withLock { runSuspendCatching { brain.resetSession() } }
            publish(lastEvent = SessionEvent.NONE)
        }
        when {
            mode == ShuffleMode.OFF && (wasSmart || previous == ShuffleMode.RANDOM) -> restoreOriginalOrder(shuffle = false)
            mode == ShuffleMode.RANDOM && wasSmart -> restoreOriginalOrder(shuffle = true)
            mode == ShuffleMode.RANDOM && previous == ShuffleMode.OFF -> shuffleUpcomingInPlace()
        }
    }

    /**
     * Puts the user's original running order back after the song playing
     * ([shuffle]: in a random order, for RANDOM). The protected songs still to
     * come (the user's: Play next, Add to queue; and any the user moved, a
     * pick included) stay, in their order, each as far along as it was: after
     * as many songs of the restored order as there were free songs before it
     * (all of them, if there were more). So RANDOM then OFF gives back exactly
     * the queue there was, and a song added at the end stays at the end.
     */
    private suspend fun restoreOriginalOrder(shuffle: Boolean) {
        val original = preShuffleQueue
        if (!shuffle) preShuffleQueue = null
        if (original == null) {
            generated.clear()
            return
        }
        val state = playback.playerState.value
        val currentId = state.currentSong?.id
        val position = original.indexOfFirst { it.id == currentId }
        if (position < 0) {
            // Another list plays now (started from a car, say): nothing of the old one to restore.
            generated.clear()
            if (shuffle) preShuffleQueue = null
            return
        }
        val tail = original.drop(position + 1)

        val infos = state.infos()
        val currentTail = state.queue.drop(state.queueIndex + 1)
        val queuedByUser = state.queue.filterIndexed { i, _ -> i > state.queueIndex && infos[i].isProtected }

        // A kept song that also sits in the restored order plays where the
        // user put it, not twice: one occurrence is dropped from the tail.
        val toDrop = HashMap<Long, Int>(queuedByUser.size)
        for (queued in queuedByUser) {
            toDrop[queued.id] = (toDrop[queued.id] ?: 0) + 1
        }
        val restored = ArrayList<Song>(tail.size)
        for (song in tail) {
            val remaining = toDrop[song.id]
            if (remaining != null && remaining > 0) {
                toDrop[song.id] = remaining - 1
            } else {
                restored += song
            }
        }
        val ordered = if (shuffle) restored.shuffled(random) else restored
        generated.clear()
        if (ordered.isEmpty() && queuedByUser.isEmpty() && currentTail.isEmpty()) return
        val upcoming = mutableListOf<Song>()
        var freeBefore = 0
        var used = 0
        for (i in state.queueIndex + 1 until state.queue.size) {
            if (!infos[i].isProtected) {
                freeBefore++
                continue
            }
            while (used < minOf(freeBefore, ordered.size)) upcoming += ordered[used++]
            upcoming += state.queue[i]
        }
        while (used < ordered.size) upcoming += ordered[used++]
        writeQueue { playback.replaceQueueRange(state.queueIndex + 1, state.queue.size, upcoming, QueueOrigin.LIST) }
    }

    /**
     * OFF to RANDOM: the free songs still to come shuffled among their own
     * places; the user's songs and the ones the user moved stay where they are.
     */
    private suspend fun shuffleUpcomingInPlace() {
        val state = playback.playerState.value
        preShuffleQueue = state.queue
        val infos = state.infos()
        // From the first free song: what comes before it stays as it is.
        val from = (state.queueIndex + 1 until state.queue.size).firstOrNull { !infos[it].isProtected } ?: return
        if ((from until state.queue.size).count { !infos[it].isProtected } < 2) return
        val order = state.shuffledInPlace(from)
        writeQueue { playback.replaceQueueRange(from, state.queue.size, order, QueueOrigin.LIST) }
    }

    // -- Controls (the Smart Shuffle sheet) ---------------------------------------------

    fun setEnergyTarget(target: Float?) {
        val normalized = target?.coerceIn(0f, 1f)
        if (_config.value.energyTarget == normalized) return
        _config.value = _config.value.copy(energyTarget = normalized)
        scheduleSmartRefresh()
    }

    /** Apply a human-readable Smart Shuffle personality preset. */
    fun setSmartStyle(style: SmartShuffleStyle) {
        val activated = ensureShuffleActive()
        val preset = SmartPreset.forStyle(style)
        _config.value = _config.value.copy(
            style = style,
            familiarity = preset.familiarity,
            discovery = preset.discovery,
            variety = preset.variety,
            temperature = temperatureForVariety(preset.variety),
        )
        if (!activated) refreshUpcomingQueue()
    }

    fun setFamiliarity(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (_config.value.familiarity == clamped) return
        _config.value = _config.value.copy(familiarity = clamped)
        scheduleSmartRefresh()
    }

    fun setDiscovery(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (_config.value.discovery == clamped) return
        _config.value = _config.value.copy(discovery = clamped)
        scheduleSmartRefresh()
    }

    fun setVariety(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (_config.value.variety == clamped) return
        _config.value = _config.value.copy(variety = clamped, temperature = temperatureForVariety(clamped))
        scheduleSmartRefresh()
    }

    /** Restore DataStore values without turning shuffle on as a side effect. */
    fun applyPersistedSmartSettings(style: SmartShuffleStyle, familiarity: Float, discovery: Float, variety: Float) {
        val v = variety.coerceIn(0f, 1f)
        _config.value = _config.value.copy(
            style = style,
            familiarity = familiarity.coerceIn(0f, 1f),
            discovery = discovery.coerceIn(0f, 1f),
            variety = v,
            temperature = temperatureForVariety(v),
        )
    }

    /**
     * Choosing a mood is a request for it to take effect now, so this also
     * turns Smart Shuffle on when it is off (before the config write, so the
     * refresh sees the new mode).
     */
    fun setMoodFilter(mood: MoodFilter?) {
        val activated = mood != null && ensureShuffleActive()
        _config.value = _config.value.copy(moodFilter = mood)
        if (!activated) refreshUpcomingQueue()
    }

    /** @return true when this call switched Smart Shuffle on. */
    private fun ensureShuffleActive(): Boolean {
        val current = playback.playerState.value.shuffleMode
        if (current == ShuffleMode.SMART || current == ShuffleMode.JOURNEY) return false
        activate(ShuffleMode.SMART)
        return true
    }

    /**
     * Turns Smart Shuffle on (or restarts it: a fresh session from the song
     * playing), as "Start Mix" on Home does.
     */
    fun activateSmartShuffle() {
        onShuffleModeChosen(ShuffleMode.SMART)
        activate(ShuffleMode.SMART)
    }

    /**
     * A real transition INTO Smart Shuffle or Journey. The re-entrancy guard
     * goes up BEFORE the mode changes, so the top-up can't append to the old
     * linear queue in between. Then a new session starts (S_t reseeds from
     * the song playing), the queue is snapshotted for the restore, and the
     * free list songs still to come are dropped so the rolling top-up takes
     * over. The user's songs (wherever they sit), songs the user moved and a
     * batch already appended stay; the song playing and the history are untouched.
     */
    private fun activate(mode: ShuffleMode) {
        val scope = managerScope
        if (scope == null || !scope.isActive) {
            playback.setShuffleMode(mode)
            return
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutationDepth.incrementAndGet()
            var completedNormally = false
            try {
                playback.setShuffleMode(mode)
                val initialState = playback.playerState.value
                if (preShuffleQueue == null) preShuffleQueue = initialState.queue
                val initialGeneration = initialState.queueGeneration
                mutex.withLock {
                    val current = playback.playerState.value.currentSong?.id
                    runSuspendCatching {
                        brain.resetSession()
                        if (current != null && inLibrary(current)) brain.onTrackStarted(current)
                    }
                    val live = playback.playerState.value
                    if (live.shuffleMode == mode && live.queueGeneration == initialGeneration) {
                        val runs = live.freeListRuns()
                        if (runs.isNotEmpty()) mutateQueue { removeRuns(runs) }
                    }
                }
                publish(lastEvent = SessionEvent.SEEDED)
                completedNormally = true
            } finally {
                if (mutationDepth.decrementAndGet() == 0) {
                    if (completedNormally) {
                        react(playback.playerState.value.toSignal())
                    } else if (scope.isActive) {
                        scope.launch { if (!isMutatingQueue) react(playback.playerState.value.toSignal()) }
                    }
                }
            }
        }
    }

    /** Debounce continuous sliders so one finger drag causes one queue refresh, not dozens. */
    private fun scheduleSmartRefresh() {
        val scope = managerScope ?: return
        configRefreshJob?.cancel()
        configRefreshJob = scope.launch {
            delay(CONFIG_REFRESH_DEBOUNCE_MS)
            refreshUpcomingQueue()
        }
    }

    /** New settings: the generated tail is re-ranked under them (the protected head stays). */
    private fun refreshUpcomingQueue() {
        if (playback.playerState.value.shuffleMode != ShuffleMode.SMART) return
        scheduleReRank()
    }

    /** Regenerate only the generated Smart Shuffle tail (the Regenerate button). */
    fun regenerateSmartQueue() = refreshUpcomingQueue()

    // -- Mix din piesa asta ----------------------------------------------------------------

    /**
     * Starts a mix from the song playing: Smart Shuffle turns on if it is off
     * (the list's own songs still to come make way, as when Smart Shuffle
     * starts), a fresh session anchors on the seed (a pick by hand: a positive
     * signal), and the free picks after the protected head are replaced by the
     * mix's first batch. The song playing, the next one and the user's
     * entries stay where they are. Starting again on another song moves the
     * mix to it. Returns false when there is nothing to start from.
     */
    fun startMix(source: MixSource = preferredMixSource, selected: CatalogTrack? = null): Boolean {
        val scope = managerScope?.takeIf { it.isActive } ?: return false
        val state = playback.playerState.value
        // A library song, or a song an online mix prepared (its YouTube Music id is known).
        val seed = state.currentSong?.takeIf { canMixFrom(it) } ?: return false
        // A catalog tap can play the phone's copy. Retain the exact radio, even with no online URI.
        val seedVideoId = OnlineSongs.keyOf(seed.uri)?.let(OnlineSongs::videoIdOf) ?: selected?.takeIf {
            CatalogTrack.isVideoId(it.videoId) && TrackIdentity.same(
                TrackIdentity.of(it.title, it.artists.firstOrNull().orEmpty(), it.durationMs ?: 0),
                TrackIdentity.of(seed.title, seed.artist, seed.durationMs),
            )
        }?.videoId
        if (_journey.value != null) finishJourney(revertToSmart = false)
        if (_mix.value == null) modeBeforeMix = state.shuffleMode
        val mixState = MixState(
            seedSongId = seed.id,
            seedTitle = seed.title,
            seedArtist = seed.artist,
            startedAtMillis = System.currentTimeMillis(),
            source = source,
            generation = mixGeneration.incrementAndGet(),
        )
        _mix.value = mixState
        onlinePicks.clear()
        DiagnosticsLog.line("MIX", "start seed=${seed.id} source=$source generation=${mixState.generation}")
        // The online side starts from the same seed; with OFFLINE it makes no request at all.
        online.start(sessionKey(mixState), source,
            SeedTrack(
                seed.title, seed.artist, seed.album.ifBlank { null }, seed.durationMs,
                videoId = seedVideoId,
                // The library's file, to recognise by its sound when the tags don't find it.
                uri = seed.uri.takeIf { seedVideoId == null },
                genre = seed.genre,
            ),
            ::avoidKeys)
        reRankJob?.cancel()
        // As in activate: the guard goes up before the mode changes, so the
        // top-up can't append to the old queue in between.
        val switching = state.shuffleMode != ShuffleMode.SMART
        val initialGeneration = state.queueGeneration
        val mixGen = mixState.generation
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutationDepth.incrementAndGet()
            var completedNormally = false
            try {
                if (switching) playback.setShuffleMode(ShuffleMode.SMART)
                if (preShuffleQueue == null) preShuffleQueue = state.queue
                mutex.withLock {
                    runSuspendCatching {
                        brain.resetSession()
                        // The brain knows library songs only; an online seed leaves it to follow
                        // the library songs the mix plays.
                        if (inLibrary(seed.id)) {
                            brain.onTrackStarted(seed.id)
                            brain.onManualSelect(seed.id)
                        }
                    }
                    if (switching && _mix.value?.generation == mixGen) {
                        val live = playback.playerState.value
                        if (live.shuffleMode == ShuffleMode.SMART && live.queueGeneration == initialGeneration) {
                            val runs = live.freeListRuns()
                            if (runs.isNotEmpty()) mutateQueue { removeRuns(runs) }
                        }
                    }
                }
                if (_mix.value?.generation == mixGen) {
                    publish(lastEvent = SessionEvent.MANUAL_ANCHOR)
                    reRankTail()
                }
                completedNormally = true
            } finally {
                if (mutationDepth.decrementAndGet() == 0) {
                    if (completedNormally) {
                        react(playback.playerState.value.toSignal())
                    } else if (scope.isActive) {
                        scope.launch { if (!isMutatingQueue) react(playback.playerState.value.toSignal()) }
                    }
                }
            }
        }
        return true
    }

    /**
     * "Oprește mixul": the mix ends and the shuffle mode from before it comes
     * back. From Smart Shuffle, the songs already queued stay and the next
     * batches are Smart Shuffle's; from off (or random), the original running
     * order comes back after the song playing, the user's entries kept, as
     * when Smart Shuffle is switched off.
     */
    fun stopMix() {
        if (_mix.value == null) return
        val previous = modeBeforeMix ?: ShuffleMode.SMART
        endMix()
        val restore = if (previous == ShuffleMode.JOURNEY) ShuffleMode.SMART else previous
        if (restore != playback.playerState.value.shuffleMode) chooseShuffleMode(restore)
    }

    private fun endMix() {
        if (_mix.value != null) online.stop()
        _mix.value = null
        modeBeforeMix = null
        onlinePicks.clear()
    }

    private fun sessionKey(mix: MixState) = MixSessionKey(mix.seedSongId, mix.startedAtMillis, mix.generation)

    /** True while a mix with online songs runs. */
    private fun onlineMixRunning(): Boolean = _mix.value?.source.let { it != null && it != MixSource.OFFLINE }

    private fun queueTarget() = if (onlineMixRunning()) ONLINE_QUEUE_TARGET else QUEUE_TARGET

    /**
     * What must not come again automatically, as recordings (so a library
     * song and its online copy count as one): the queue as it is and the
     * recent plays. The user's own duplicates stay in the queue; nothing
     * automatic is added on top of them.
     */
    private suspend fun avoidKeys(): Set<String> {
        val queue = playback.playerState.value.queue
        val recent = runSuspendCatching { library.songsByIds(history.recentSongIds(_config.value.recentWindowMillis).toList()) }.getOrDefault(emptyList())
        return (queue + recent).mapTo(HashSet()) { TrackIdentity.of(it.title, it.artist, it.durationMs).key }
    }

    /**
     * Online picks of [mix] ready now, up to [max], as the queue's songs: the
     * library's song when it has the recording, the prepared file otherwise.
     * A pick already in [exclude] (queued, recent) is not added again.
     */
    private suspend fun takeOnlinePicks(mix: MixState, max: Int, prefixIds: List<Long>, exclude: MutableSet<Long>): List<Song> {
        if (mix.source == MixSource.OFFLINE || max <= 0) return emptyList()
        val out = mutableListOf<Song>()
        // A pick dropped as a repeat leaves its place to the next one ready (a few rounds at most).
        var rounds = 0
        try {
            while (out.size < max && rounds++ < MAX_ONLINE_ROUNDS) {
                val picks = online.take(sessionKey(mix), max - out.size)
                if (picks.isEmpty()) break
                out += readySongs(picks, prefixIds, exclude)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            // The online side never stops the queue: the library's mix fills in.
            brainLog.write(listOf("MIX online picks failed: ${t.javaClass.simpleName}"))
            DiagnosticsLog.error("ONLINE_MIX", "taking ready picks failed", t)
        }
        return out
    }

    private suspend fun readySongs(picks: List<ReadyPick>, prefixIds: List<Long>, exclude: MutableSet<Long>): List<Song> {
        val out = mutableListOf<Song>()
        val recordingKeys = avoidKeys().toMutableSet()
        for (pick in picks) {
            val song = when (pick) {
                is ReadyPick.Local -> library.songById(pick.songId)
                is ReadyPick.Prepared -> pick.candidate.track.let { t ->
                    OnlineSongs.song(t.videoId, "file://" + pick.audio.path, t.title, t.artist, t.album.orEmpty(),
                        pick.audio.durationMs, pick.audio.sampleRateHz, pick.audio.bitDepth)
                }
            } ?: continue
            if (song.id in exclude || song.id in prefixIds) continue
            val identity = TrackIdentity.of(song.title, song.artist, song.durationMs).key
            if (!recordingKeys.add(identity)) continue
            exclude += song.id
            onlinePicks[song.id] = pick.candidate.videoId
            out += song
        }
        return out
    }

    /**
     * An online pick of the running mix became ready. It joins the end of
     * the queue at once when the queue is not already [ONLINE_EXTRA] past
     * its target; otherwise it waits for the next top-up. Never for another
     * mix's session, never outside Smart Shuffle, never while this manager
     * is writing the queue.
     */
    private suspend fun onOnlineReady(key: MixSessionKey) {
        try {
            appendReadyOnline(key)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            brainLog.write(listOf("MIX online append failed: ${t.javaClass.simpleName}"))
            DiagnosticsLog.error("ONLINE_MIX", "appending a ready pick failed", t)
        }
    }

    private suspend fun appendReadyOnline(key: MixSessionKey) {
        val mix = _mix.value ?: return
        if (sessionKey(mix) != key || isMutatingQueue) return
        mutex.withLock {
            val state = playback.playerState.value
            val current = _mix.value ?: return
            if (sessionKey(current) != key || state.shuffleMode != ShuffleMode.SMART || state.currentSong == null) return
            val ahead = state.queue.size - state.queueIndex - 1
            if (ahead >= queueTarget() + ONLINE_EXTRA) return
            val exclude = buildExcludeSet(state.queue.map { it.id }).toMutableSet()
            val songs = takeOnlinePicks(current, 1, state.queue.drop(state.queueIndex + 1).map { it.id }, exclude)
            if (songs.isEmpty()) return
            pruneGenerated(playback.playerState.value.queue)
            songs.forEach { generated.add(it.id) }
            mutateQueue { playback.addToQueueAll(songs, QueueOrigin.AUTO) }
            // An ONLINE mix that ran dry (the last song ended while this one was prepared): go on.
            val ranDry = ahead == 0 && !state.isPlaying && state.durationMs > 0 &&
                state.positionMs >= state.durationMs - ENDED_SLACK_MS
            if (ranDry) {
                playback.skipToQueueItem(state.queueIndex + 1)
                playback.play()
            }
            publish(lastEvent = null)
            brainLog.write(listOf("MIX online seed=${current.seedSongId} appended=${songs.size} ahead=${ahead + songs.size}" +
                if (ranDry) " resumed" else ""))
        }
    }

    // -- Journey (Sonic Adventure) ------------------------------------------------------

    /**
     * Begin a journey from the current song to [destinationSongId] over
     * [steps] songs: each step plays a real song near a point sliding along
     * the straight line between the two in the 24-D space.
     */
    suspend fun startJourney(destinationSongId: Long, steps: Int, mood: MoodFilter? = null): Boolean {
        val current = playback.playerState.value.currentSong ?: return false
        if (!brain.available || current.id == destinationSongId) return false
        _journey.value = JourneyState(
            fromSongId = current.id,
            toSongId = destinationSongId,
            totalSteps = steps.coerceIn(JourneyState.MIN_STEPS, JourneyState.MAX_STEPS),
        )
        _journeyMood.value = mood
        journeyAnchorSongId = current.id
        endMix()
        activate(ShuffleMode.JOURNEY)
        return true
    }

    /** User pressed Cancel in the Smart Shuffle sheet. */
    fun cancelJourney() = finishJourney()

    /**
     * One teardown for every way a journey ends. [revertToSmart] is false
     * when the user explicitly chose a mode, which must win.
     */
    private fun finishJourney(revertToSmart: Boolean = true) {
        _journey.value = null
        _journeyMood.value = null
        journeyAnchorSongId = null
        if (revertToSmart && playback.playerState.value.shuffleMode == ShuffleMode.JOURNEY) {
            playback.setShuffleMode(ShuffleMode.SMART)
        }
    }

    /** The shuffle button: off turns Smart Shuffle on, anything else turns shuffle off. */
    fun toggleShuffle() {
        val current = playback.playerState.value.shuffleMode
        chooseShuffleMode(if (current == ShuffleMode.OFF) ShuffleMode.SMART else ShuffleMode.OFF)
    }

    /**
     * Picks a shuffle mode. Ends any running journey FIRST, and only a real
     * switch INTO Smart Shuffle clears the linear queue. The upcoming-order
     * rewrites of the other transitions follow from the state change
     * ([onModeTransition]).
     */
    fun chooseShuffleMode(mode: ShuffleMode) {
        val wasSmart = playback.playerState.value.shuffleMode.let {
            it == ShuffleMode.SMART || it == ShuffleMode.JOURNEY
        }
        onShuffleModeChosen(mode)
        if (mode == ShuffleMode.SMART && !wasSmart) activate(mode) else playback.setShuffleMode(mode)
    }

    fun onShuffleModeChosen(mode: ShuffleMode) {
        if (_journey.value != null && mode != ShuffleMode.JOURNEY) finishJourney(revertToSmart = false)
    }

    // -- Filling the queue ----------------------------------------------------------------

    /** Appends picks at the very end when fewer than [REFILL_BELOW] are left ahead. Never reorders. */
    private suspend fun maybeTopUp(mode: ShuffleMode, queueIndex: Int, queueSize: Int, waitingSession: MixSessionKey? = null) {
        val refillBelow = when {
            mode == ShuffleMode.JOURNEY -> JOURNEY_LOOKAHEAD
            onlineMixRunning() -> ONLINE_REFILL_BELOW
            else -> REFILL_BELOW
        }
        if (queueSize - queueIndex - 1 >= refillBelow) return
        mutex.withLock {
            // Re-check under the lock; state (the mode included) may have moved while waiting.
            if (waitingSession != null && (_mix.value?.let(::sessionKey) != waitingSession || onlineCanDeliver())) return
            val state = playback.playerState.value
            if (state.shuffleMode != mode) return
            val current = state.currentSong ?: return
            val ahead = state.queue.size - state.queueIndex - 1
            if (ahead >= refillBelow) return
            val exclude = buildExcludeSet(state.queue.map { it.id }).toMutableSet()
            if (mode == ShuffleMode.JOURNEY) {
                fillJourney(current, ahead, exclude)
            } else {
                fillSmart(current, state.queue.drop(state.queueIndex + 1).map { it.id }, ahead, exclude)
            }
        }
    }

    /** One brain batch topping the queue up to [QUEUE_TARGET], appended at the end. */
    private suspend fun fillSmart(current: Song, prefix: List<Long>, ahead: Int, exclude: MutableSet<Long>) {
        val need = queueTarget() - ahead
        if (need <= 0) return
        val (songs, plan) = pickSongs(current, prefix, need, exclude, replacedTail = emptyList())
        if (songs.isEmpty()) return
        pruneGenerated(playback.playerState.value.queue)
        songs.forEach { generated.add(it.id) }
        mutateQueue { playback.addToQueueAll(songs, QueueOrigin.AUTO) }
        publish(lastEvent = null, plan = plan)
        brainLog.write(ShuffleBrainLogFormatter.format(_telemetry.value, "queue"))
    }

    /**
     * Up to [need] songs from the brain after [prefixIds], random library
     * picks for whatever it could not supply, so playback never stalls.
     * Records why each was picked and remembers them as session picks.
     */
    private suspend fun pickSongs(
        current: Song,
        prefixIds: List<Long>,
        need: Int,
        exclude: MutableSet<Long>,
        replacedTail: List<Long>,
    ): Pair<List<Song>, QueuePlan> {
        if (need <= 0) return emptyList<Song>() to QueuePlan.EMPTY
        val mix = _mix.value
        if (mix == null || mix.source == MixSource.OFFLINE) return pickLocal(current, prefixIds, need, exclude, replacedTail)
        // ONLINE: online songs only, as they become ready; the library only when none can come.
        if (mix.source == MixSource.ONLINE && onlineCanDeliver()) {
            return takeOnlinePicks(mix, need, prefixIds, exclude).take(need) to QueuePlan.EMPTY
        }
        // Online picks ready now; the library's mix fills the rest, so playback never waits.
        val onlineMax = if (mix.source == MixSource.ONLINE) need else maxOf(1, need / 3)
        val fromOnline = takeOnlinePicks(mix, onlineMax, prefixIds, exclude)
        val (local, plan) = pickLocal(current, prefixIds, need - fromOnline.size, exclude, replacedTail)
        val merged = if (mix.source == MixSource.ONLINE) fromOnline + local else interleave(local, fromOnline)
        return merged.take(need) to plan
    }

    /**
     * Whether online songs can still come for the running mix: the song is
     * being looked up, or was found and a recommendation is ready, being
     * prepared, waiting its turn or to be tried again. Not when the song was
     * not found or the network failed, nor when every recommendation was
     * turned down or is held (waiting for Wi-Fi, no space): then an ONLINE mix
     * lets the library fill in rather than fall silent.
     */
    private fun onlineCanDeliver(): Boolean = online.state.value.canDeliver()

    /** COMBINED: one library song, then an online one every third place, the rest in order. */
    private fun interleave(local: List<Song>, fromOnline: List<Song>): List<Song> {
        val out = mutableListOf<Song>()
        val l = local.iterator()
        val o = fromOnline.iterator()
        while (l.hasNext() || o.hasNext()) {
            val slot = out.size
            if (o.hasNext() && (slot % 3 == 1 || !l.hasNext())) out += o.next() else if (l.hasNext()) out += l.next() else out += o.next()
        }
        return out
    }

    /** Up to [need] songs from the library: the brain's, then random ones. */
    private suspend fun pickLocal(
        current: Song,
        prefixIds: List<Long>,
        need: Int,
        exclude: MutableSet<Long>,
        replacedTail: List<Long>,
    ): Pair<List<Song>, QueuePlan> {
        if (need <= 0) return emptyList<Song>() to QueuePlan.EMPTY
        // A computer's song playing has no vector: the batch follows the last library song
        // queued before it instead, or the random picks below fill in when there is none.
        val anchor = current.id.takeIf(::inLibrary) ?: prefixIds.lastOrNull(::inLibrary)
        val mixState = _mix.value
        // The brain's mix needs a library seed; from an online seed the library's part is Smart Shuffle's.
        val mixPlan = if (mixState != null && inLibrary(mixState.seedSongId) && brain.available && anchor != null) {
            runSuspendCatching {
                brain.prepare()
                brain.mix(
                    MixRequest(
                        seedSongId = mixState.seedSongId,
                        currentSongId = anchor!!,
                        prefixIds = prefixIds.filter(::inLibrary),
                        excludeIds = exclude,
                        count = need,
                        seed = random.nextLong(),
                    ),
                )
            }.getOrDefault(QueuePlan.EMPTY).takeIf { it.songIds.isNotEmpty() }
        } else {
            null
        }
        if (mixPlan != null && mixState != null) {
            _mix.value = _mix.value?.takeIf { it.seedSongId == mixState.seedSongId }
                ?.copy(batches = mixState.batches + 1, lastReport = mixPlan.mix)
            mixPlan.mix?.let { r ->
                // Ids and timings only: no titles in the log.
                brainLog.write(
                    listOf(
                        "MIX seed=${mixState.seedSongId} batch=${mixState.batches + 1} songs=${mixPlan.songIds.size} " +
                            "candidates seed=${r.fromSeed} session=${r.fromSession} habits=${r.fromHabits} rare=${r.fromRare} " +
                            "merged=${r.merged} gated=${r.gatedOut} new=${r.newPlaced}/${r.newCap} filled=${r.filled} " +
                            "history=${String.format(Locale.ROOT, "%.2f", r.historyConfidence)} " +
                            "session=${String.format(Locale.ROOT, "%.2f", r.sessionConfidence)} " +
                            "feedback=${r.feedbackEvents} ms=${String.format(Locale.ROOT, "%.2f", r.elapsedMs)}",
                    ),
                )
            }
        }
        val plan = if (mixPlan != null) {
            mixPlan
        } else if (brain.available && anchor != null) {
            runSuspendCatching {
                brain.prepare()
                brain.generate(
                    QueueRequest(
                        currentSongId = anchor!!,
                        prefixIds = prefixIds.filter(::inLibrary),
                        excludeIds = exclude,
                        replacedTail = replacedTail,
                        count = need,
                        seed = random.nextLong(),
                    ),
                )
            }.getOrDefault(QueuePlan.EMPTY)
        } else {
            QueuePlan.EMPTY
        }

        val byId = library.songsByIds(plan.songIds).associateBy { it.id }
        // A pick whose row cannot be loaded is skipped; the random valve below fills its slot.
        val songs = plan.songIds.distinct().mapNotNull { byId[it] }.filter { it.id !in prefixIds }.toMutableList()
        songs.forEach { exclude.add(it.id) }
        var attempts = 0
        while (songs.size < need && attempts < MAX_FALLBACK_ATTEMPTS) {
            attempts++
            val id = library.randomSongId(exclude) ?: break
            exclude.add(id)
            library.songById(id)?.let { songs += it }
        }
        val traces = plan.traces.associateBy { it.trackId }
        songs.forEach { song ->
            traces[song.id]?.let { decisions[song.id] = QueuedDecision(it, song.title, song.artist) }
            sessionPicks.addLast(song.id)
        }
        while (sessionPicks.size > SESSION_MEMORY) sessionPicks.removeFirst()
        return songs.take(need) to plan
    }

    /** Journey steps, one song at a time; arriving hands back to Smart Shuffle. */
    private suspend fun fillJourney(current: Song, alreadyAhead: Int, exclude: MutableSet<Long>) {
        var ahead = alreadyAhead
        var previous = playback.playerState.value.queue.lastOrNull()?.id ?: current.id
        var attempts = 0
        while (ahead < JOURNEY_LOOKAHEAD && attempts < MAX_FALLBACK_ATTEMPTS) {
            attempts++
            val state = _journey.value ?: return
            if (state.isComplete) {
                finishJourney()
                return
            }
            val t = ((state.step + 1).toFloat() / state.totalSteps).coerceIn(0f, 1f)
            val plan = runSuspendCatching {
                brain.journeyStep(state.fromSongId, state.toSongId, t, previous, exclude)
            }.getOrDefault(QueuePlan.EMPTY)
            // No path (an endpoint not indexed yet, nothing left near the
            // line): hand back to Smart Shuffle rather than wander at random.
            val id = plan.songIds.firstOrNull() ?: run {
                finishJourney()
                return
            }
            exclude.add(id)
            val song = library.songById(id) ?: continue
            _journey.value = state.copy(step = state.step + 1)
            plan.traces.firstOrNull()?.let { decisions[id] = QueuedDecision(it, song.title, song.artist) }
            pruneGenerated(playback.playerState.value.queue)
            generated.add(id)
            mutateQueue { playback.addToQueue(song, QueueOrigin.AUTO) }
            sessionPicks.addLast(id)
            while (sessionPicks.size > SESSION_MEMORY) sessionPicks.removeFirst()
            previous = id
            ahead++
            publish(lastEvent = null, plan = plan)
            brainLog.write(ShuffleBrainLogFormatter.format(_telemetry.value, "journey step ${state.step + 1}/${state.totalSteps}"))
        }
    }

    private suspend fun buildExcludeSet(queueIds: List<Long>): Set<Long> =
        history.recentSongIds(_config.value.recentWindowMillis).toHashSet().apply {
            addAll(queueIds)
            addAll(sessionPicks)
        }

    // -- Telemetry and the self-test -------------------------------------------------------

    /** Runs the brain's synthetic self-test, logs it and puts the report in [telemetry]. */
    suspend fun runBrainSelfTest(): String {
        val report = mutex.withLock {
            runSuspendCatching { brain.runSelfTest() }.getOrElse { "RESULT: FAIL (self-test could not run: ${it.message})" }
        }
        brainLog.write(ShuffleBrainLogFormatter.formatSelfTest(report))
        _telemetry.value = _telemetry.value.copy(selfTestReport = report, updatedAtMillis = System.currentTimeMillis())
        return report
    }

    /** Refreshes S_t (and the audit, when a plan is given) in [telemetry]. */
    private suspend fun publish(lastEvent: SessionEvent?, plan: QueuePlan? = null) {
        val vector = runSuspendCatching { brain.sessionVector() }.getOrNull()
        val size = runSuspendCatching { brain.librarySize() }.getOrDefault(_telemetry.value.librarySize)
        val previous = _telemetry.value
        _telemetry.value = previous.copy(
            sessionVector = vector?.toList() ?: emptyList(),
            hasSession = vector != null,
            lastEvent = lastEvent ?: previous.lastEvent,
            audit = plan?.audit ?: previous.audit,
            upcoming = upcomingDecisions(),
            nowPlaying = playingDecision(),
            librarySize = size,
            engineAvailable = brain.available,
            updatedAtMillis = System.currentTimeMillis(),
        )
    }

    private fun publishUpcoming() {
        val upcoming = upcomingDecisions()
        val playing = playingDecision()
        val current = _telemetry.value
        if (upcoming != current.upcoming || playing != current.nowPlaying) {
            _telemetry.value = current.copy(upcoming = upcoming, nowPlaying = playing)
        }
    }

    private fun playingDecision(): QueuedDecision? =
        playback.playerState.value.currentSong?.id?.takeIf { it in generated }?.let { decisions[it] }

    private fun upcomingDecisions(): List<QueuedDecision> {
        val state = playback.playerState.value
        return state.queue.drop(state.queueIndex + 1).filter { it.id in generated }.mapNotNull { decisions[it.id] }
    }

    private data class SmartPreset(val familiarity: Float, val discovery: Float, val variety: Float) {
        companion object {
            fun forStyle(style: SmartShuffleStyle) = when (style) {
                SmartShuffleStyle.BALANCED -> SmartPreset(0.55f, 0.45f, 0.45f)
                SmartShuffleStyle.FAMILIAR -> SmartPreset(0.85f, 0.15f, 0.30f)
                SmartShuffleStyle.DISCOVER -> SmartPreset(0.30f, 0.85f, 0.65f)
                SmartShuffleStyle.FLOW -> SmartPreset(0.50f, 0.35f, 0.28f)
            }
        }
    }

    companion object {
        /**
         * The rolling lookahead: when fewer than [REFILL_BELOW] songs are left
         * ahead, picks are appended at the end up to [QUEUE_TARGET] (so two or
         * three at a time while listening, never a rebuild).
         */
        const val QUEUE_TARGET = 12
        const val REFILL_BELOW = 10

        /**
         * While an online mix runs: a shorter lookahead, so an online song
         * prepared now is heard within a few songs instead of a dozen.
         */
        const val ONLINE_QUEUE_TARGET = 5

        /** A song paused this close to its end has ended (the queue ran out). */
        const val ENDED_SLACK_MS = 1_500L
        const val ONLINE_REFILL_BELOW = 4

        /** How far past its target the queue may grow for an online pick that just became ready. */
        const val ONLINE_EXTRA = 2

        private const val MAX_ONLINE_ROUNDS = 3

        /** Heard under this share: a fast skip (the brain's rule, Smart Shuffle's too). */
        const val FAST_SKIP_FRACTION = 0.2f

        /** Played this far, an online song counts as played to its end (for keeping it by itself). */
        const val FINISHED_FRACTION = 0.9f

        /** Plays to the end after which [autoKeep] keeps an online song. */
        const val AUTO_KEEP_AFTER = 2

        /** A journey is queued a step at a time, so it can end the moment the user leaves it. */
        const val JOURNEY_LOOKAHEAD = 4
        const val SESSION_MEMORY = 50

        private const val MAX_FALLBACK_ATTEMPTS = QUEUE_TARGET * 3
        private const val CONFIG_REFRESH_DEBOUNCE_MS = 220L

        fun temperatureForVariety(variety: Float): Float =
            (0.06f + variety.coerceIn(0f, 1f) * 0.58f).coerceIn(0.06f, 0.64f)
    }
}
