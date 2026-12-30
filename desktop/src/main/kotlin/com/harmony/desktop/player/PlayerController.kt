package com.harmony.desktop.player

import com.harmony.core.remote.ControlAction
import com.harmony.core.remote.ControlRequest
import com.harmony.core.remote.PhoneLink
import com.harmony.core.remote.PlayRequest
import com.harmony.core.remote.RemoteRenderer
import com.harmony.core.remote.RemoteRepeat
import com.harmony.core.remote.RemoteRequest
import com.harmony.core.remote.RemoteState
import com.harmony.core.remote.RemoteStatus
import com.harmony.core.remote.RemoteTrack
import com.harmony.core.remote.cache.CacheWant
import com.harmony.core.remote.cache.MediaCache
import com.harmony.desktop.engine.AudioEngine
import com.harmony.desktop.engine.EngineStatus
import com.harmony.desktop.engine.Upcoming
import com.harmony.desktop.library.LocalTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What's playing, wherever it came from, for the screen. */
data class NowPlaying(
    val key: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    /** A cover: a local file path for the library, a URL for the phone. */
    val art: Art?,
    val quality: String?,
    /** The phone it's coming from; null when it's the computer's own music. */
    val fromPhone: String? = null,
    val upNext: List<UpNext> = emptyList(),
    /** Playing on the phone itself (linked here), not on this computer. */
    val onPhone: Boolean = false,
)

sealed interface Art {
    data class Local(val track: LocalTrack) : Art
    data class Url(val url: String) : Art
}

/**
 * [label]: where it comes from, in the shared queue ("Next up", "Recommended");
 * null when not told. [entryId]: its entry in the shared queue, which can be
 * edited from here; null otherwise.
 */
data class UpNext(
    val title: String,
    val artist: String,
    val art: Art?,
    val queueIndex: Int?,
    val label: String? = null,
    val entryId: String? = null,
)

enum class Repeat { OFF, ALL, ONE }

/**
 * The computer's player: its own music from the library, or the phone's
 * through Harmony Connect ([RemoteRenderer]). One [AudioEngine] serves both.
 *
 * With the phone in charge the queue lives on the phone. A phone that allows
 * it ([PlayRequest.autoAdvance]) lets the computer go straight on to the
 * song it said comes next, at the end of a song or when next is pressed
 * here, and then follows; otherwise next and previous are passed to the
 * phone as requests and the end of a song is only reported.
 *
 * The phone's songs are fetched whole in the background ([MediaCache]), so
 * seeking and the next song don't wait on the Wi-Fi.
 */
class PlayerController(
    private val engine: AudioEngine,
    private val cache: MediaCache? = null,
    /** This computer, as the shared queue names it: a phone's song that is ours ("pc:<id>:...") plays from our own file. */
    private val pcId: String? = null,
    /** The file of this computer's song by its id for phones (PcMedia.file); none in tests that don't need it. */
    private val localFile: (String) -> java.io.File? = { null },
) : RemoteRenderer {
    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val _queue = MutableStateFlow<List<LocalTrack>>(emptyList())
    val queue: StateFlow<List<LocalTrack>> = _queue.asStateFlow()
    private val _index = MutableStateFlow(-1)
    val index: StateFlow<Int> = _index.asStateFlow()

    /**
     * What the shuffle and repeat buttons show: the computer's own modes, or
     * the phone's while it plays here (it owns that queue).
     */
    private val _shuffle = MutableStateFlow(false)
    val shuffle: StateFlow<Boolean> = _shuffle.asStateFlow()
    private val _repeat = MutableStateFlow(Repeat.OFF)
    val repeat: StateFlow<Repeat> = _repeat.asStateFlow()

    /** The computer's own modes, for its own music. */
    private var localShuffle = false
    private var localRepeat = Repeat.OFF

    /** How long this computer's own songs fade into each other, seconds (0: none). */
    @Volatile var crossfadeSeconds: Int = 0
        set(value) {
            field = value.coerceIn(0, 12)
            applyCrossfade()
        }

    /** The phone's crossfade while it plays here (null: a phone that doesn't say, so this computer's). */
    @Volatile private var remoteCrossfade: Int? = null

    /** The fade the engine uses: the phone's while it plays here, else this computer's own. */
    private fun applyCrossfade() {
        val seconds = if (_phone.value != null) remoteCrossfade ?: crossfadeSeconds else crossfadeSeconds
        engine.crossfadeMs = seconds * 1000L
    }

    private val logger = java.util.logging.Logger.getLogger("com.harmony.player")

    init {
        engine.log = { logger.info(it) }
    }

    /** The phone's modes as it last said (null: a phone that doesn't say). */
    private var remoteShuffle: Boolean? = null
    private var remoteRepeat: RemoteRepeat? = null

    /** The phone playing here now, if one is. */
    private val _phone = MutableStateFlow<String?>(null)
    val phone: StateFlow<String?> = _phone.asStateFlow()

    val engineState get() = engine.state

    private var remoteTrack: RemoteTrack? = null
    private var remoteUpNext: List<RemoteTrack> = emptyList()
    private var autoAdvance = false

    /**
     * The phone's song when the computer's own music took over: the phone
     * still sees it, paused where it was, and play on the phone brings it back.
     */
    private data class SetAside(val phone: String, val track: RemoteTrack, val upNext: List<RemoteTrack>, val autoAdvance: Boolean, val positionMs: Long)
    private var setAside: SetAside? = null

    /** Tries made to get a broken-off phone song going again, while the phone answered. */
    private var recoveries = 0

    /**
     * A phone song broke off mid-way and is being brought back: where it
     * stopped, and whether it should play then. To the phone it is loading,
     * not failed; only when the tries run out is it an error.
     */
    private class Broken(val atMs: Long, var play: Boolean)
    private var broken: Broken? = null

    /** Where the phone's song was last started here: an error past it means it had been playing. */
    private var remoteFromMs = 0L

    /** Where this computer's own song was when a phone took over. */
    private var localAtMs = 0L

    /** Own songs in a row that wouldn't play: with nothing playable the queue stops instead of running through. */
    private var localFailures = 0
    private val pending = mutableListOf<RemoteRequest>()

    /**
     * False while the phone has gone quiet ([PhoneLink.Reconnecting]): what is
     * pressed here for it then is dropped, not saved up and sent all at once
     * when it comes back (five nexts pressed into the void would skip five songs).
     */
    private var phoneAnswers = true

    /**
     * Counts the phone's songs started and left: a background job (a retry, a
     * probe) started for one does nothing once another, or none, has come.
     */
    private var remoteGeneration = 0L
    /**
     * The shared queue (Universal Queue) as the phone mirrors it: when it
     * matches the phone's song playing here, "up next" shows all of it, with
     * what the user queued and what was recommended marked.
     */
    private var shared: com.harmony.core.remote.queue.QueueState? = null

    /** Bumped on every change of the shared queue (the screens showing a linked phone's look again). */
    private val _sharedChanges = MutableStateFlow(0)
    val sharedChanges: StateFlow<Int> = _sharedChanges.asStateFlow()

    /**
     * The song of a phone that plays itself, linked here and shown ([Deck]),
     * by its content key: the shared queue can be edited from here while it
     * follows that phone. Null when no linked phone is shown.
     */
    @Volatile var linkedKey: String? = null

    /** The order songs play in when shuffling: positions in the queue. */
    private var order: List<Int> = emptyList()

    /** Where the engine goes on to by itself: a place in the local queue, or the phone's next song. */
    private data class LocalNext(val index: Int)
    private data class RemoteNext(val track: RemoteTrack)

    init {
        engine.onEnded = { onEnded() }
        engine.upcoming = { upcoming() }
        engine.onAdvanced = { onAdvanced(it) }
        engine.onError = { source, at, message -> onEngineError(source, at, message) }
    }

    fun positionMs(): Long = engine.positionMs()

    // ---- The computer's own music -------------------------------------------

    @Synchronized
    fun playLocal(tracks: List<LocalTrack>, startIndex: Int) {
        if (tracks.isEmpty()) return
        leaveRemote()
        localFailures = 0
        _queue.value = tracks
        order = makeOrder(tracks.size, startIndex.coerceIn(tracks.indices))
        startLocal(startIndex.coerceIn(tracks.indices), 0, play = true)
    }

    /**
     * Adds [tracks] to the computer's queue: right after the song playing
     * ([next], "Play next") or at its end ("Add to queue"). With nothing
     * playing here they start playing.
     */
    @Synchronized
    fun enqueue(tracks: List<LocalTrack>, next: Boolean) {
        if (tracks.isEmpty()) return
        val q = _queue.value
        if (_phone.value != null || q.isEmpty() || _index.value !in q.indices) return playLocal(tracks, 0)
        val at = if (next) _index.value + 1 else q.size
        val n = tracks.size
        _queue.value = q.take(at) + tracks + q.drop(at)
        val shifted = (if (order.size == q.size) order else makeOrder(q.size, _index.value)).map { if (it >= at) it + n else it }
        val added = (at until at + n).toList()
        order = if (next) {
            val cur = shifted.indexOf(_index.value).coerceAtLeast(0)
            shifted.take(cur + 1) + added + shifted.drop(cur + 1)
        } else shifted + added
        refreshUpNext()
    }

    /** Takes the song at [i] out of the queue (not the one playing). */
    @Synchronized
    fun removeFromQueue(i: Int) {
        val q = _queue.value
        if (_phone.value != null || i !in q.indices || i == _index.value) return
        _queue.value = q.filterIndexed { j, _ -> j != i }
        order = order.filter { it != i }.map { if (it > i) it - 1 else it }
        if (i < _index.value) _index.value = _index.value - 1
        refreshUpNext()
    }

    /**
     * Moves the upcoming song at [from] to the place of the one at [to] in
     * "up next", as shown there: shuffled, that is the order they play in,
     * and the queue itself stays as it was.
     */
    @Synchronized
    fun moveInQueue(from: Int, to: Int) {
        val q = _queue.value
        val cur = _index.value
        if (_phone.value != null || from !in q.indices || to !in q.indices || cur !in q.indices || from == to) return
        if (order.size != q.size) order = makeOrder(q.size, cur)
        val at = order.indexOf(cur)
        // What "up next" shows ([localUpNext]): after the current one, then round to the start when repeating.
        val shown = order.drop(at + 1) + if (localRepeat == Repeat.ALL) order.take(at) else emptyList()
        val a = shown.indexOf(from)
        val b = shown.indexOf(to)
        if (a < 0 || b < 0) return
        val moved = shown.toMutableList().apply { add(b, removeAt(a)) }
        // The songs before the current one keep their places, unless they are shown after it (repeating).
        val played = if (localRepeat == Repeat.ALL) emptyList() else order.take(at)
        val plays = played + cur + moved
        if (localShuffle) {
            order = plays
        } else {
            _queue.value = plays.map { q[it] }
            _index.value = played.size
            order = q.indices.toList()
        }
        refreshUpNext()
    }

    /** Leaves only the song playing in the queue. */
    @Synchronized
    fun clearUpcoming() {
        val q = _queue.value
        val cur = q.getOrNull(_index.value) ?: return
        if (_phone.value != null) return
        _queue.value = listOf(cur)
        _index.value = 0
        order = listOf(0)
        refreshUpNext()
    }

    @Synchronized
    fun playQueueItem(i: Int) {
        if (_phone.value != null) return
        if (i in _queue.value.indices) startLocal(i, 0, play = true)
    }

    @Synchronized
    fun togglePlay() {
        if (_phone.value != null) {
            if (resumeFromCopy()) return
            // Broken off and not recovered: try again from where it stopped.
            if (remoteTrack != null && engine.state.value.status == EngineStatus.ERROR) {
                recoveries = 0
                broken?.play = true
                return retryRemote(play = true)
            }
        }
        when (engine.state.value.status) {
            EngineStatus.PLAYING, EngineStatus.LOADING -> engine.pause()
            EngineStatus.IDLE -> if (_index.value >= 0) startLocal(_index.value, localAtMs, play = true)
            EngineStatus.ERROR -> if (_index.value >= 0) startLocal(_index.value, engine.positionMs(), play = true)
            else -> engine.play()
        }
    }

    /** Stops: paused, back at the start of the song. */
    @Synchronized
    fun stop() {
        engine.pause()
        seek(0)
    }

    @Synchronized
    fun next() {
        if (_phone.value != null) {
            // Straight on to the phone's next song when it allows it; the phone follows.
            val up = remoteUpNext.firstOrNull()?.takeIf { autoAdvance && it.url.isNotBlank() }
            if (up != null) return startRemote(up, remoteUpNext.drop(1), 0, play = true)
            return request(RemoteRequest.NEXT)
        }
        val i = step(+1, wrap = localRepeat != Repeat.OFF) ?: return
        startLocal(i, 0, play = true)
    }

    @Synchronized
    fun previous() {
        // A few seconds in, previous goes back to the start of the song, as on the phone.
        if (engine.positionMs() > RESTART_AFTER_MS) return seek(0)
        if (_phone.value != null) return request(RemoteRequest.PREVIOUS)
        val i = step(-1, wrap = localRepeat != Repeat.OFF) ?: return engine.seek(0)
        startLocal(i, 0, play = true)
    }

    @Synchronized
    fun seek(positionMs: Long) {
        val pos = positionMs.coerceAtLeast(0)
        val t = remoteTrack
        if (_phone.value != null && t != null) {
            // From the fetched copy once there is one: no waiting on the phone.
            val s = engine.state.value
            val playing = broken?.play ?: (s.status == EngineStatus.PLAYING || s.status == EngineStatus.LOADING)
            broken = null
            remoteFromMs = pos
            engine.load(sourceFor(t), pos, playing, s.durationMs.takeIf { it > 0 } ?: t.durationMs)
        } else {
            engine.seek(pos)
        }
    }

    val volume: Float get() = engine.volume

    @Synchronized
    fun toggleShuffle() {
        if (_phone.value != null) {
            // The phone's queue: the phone shuffles it and sends the new "up next".
            // Not while it doesn't answer: the button would show a mode the phone never got.
            if (!phoneAnswers) return
            remoteShuffle = remoteShuffle?.not()
            request(RemoteRequest.SHUFFLE)
            return publishModes()
        }
        localShuffle = !localShuffle
        order = makeOrder(_queue.value.size, _index.value.coerceAtLeast(0))
        publishModes()
        refreshUpNext()
    }

    @Synchronized
    fun cycleRepeat() {
        if (_phone.value != null) {
            if (!phoneAnswers) return
            remoteRepeat = remoteRepeat?.let { RemoteRepeat.entries[(it.ordinal + 1) % RemoteRepeat.entries.size] }
            request(RemoteRequest.REPEAT)
            return publishModes()
        }
        localRepeat = when (localRepeat) {
            Repeat.OFF -> Repeat.ALL
            Repeat.ALL -> Repeat.ONE
            Repeat.ONE -> Repeat.OFF
        }
        publishModes()
        refreshUpNext()
    }

    private fun publishModes() {
        val phone = _phone.value != null
        _shuffle.value = remoteShuffle?.takeIf { phone } ?: localShuffle
        _repeat.value = remoteRepeat?.takeIf { phone }?.let {
            when (it) {
                RemoteRepeat.OFF -> Repeat.OFF
                RemoteRepeat.ALL -> Repeat.ALL
                RemoteRepeat.ONE -> Repeat.ONE
            }
        } ?: localRepeat
    }

    private fun startLocal(i: Int, startMs: Long, play: Boolean) {
        val t = _queue.value.getOrNull(i) ?: return
        _index.value = i
        localAtMs = 0
        engine.load(t.path, startMs, play, t.durationMs)
        _nowPlaying.value = localNowPlaying(t, i)
    }

    private fun makeOrder(size: Int, first: Int): List<Int> {
        if (size == 0) return emptyList()
        return if (localShuffle) listOf(first) + (0 until size).filter { it != first }.shuffled() else (0 until size).toList()
    }

    /** The queue position [delta] steps along the play order from now, or null at an end. */
    private fun step(delta: Int, wrap: Boolean): Int? {
        val size = _queue.value.size
        if (size == 0) return null
        if (order.size != size) order = makeOrder(size, _index.value.coerceAtLeast(0))
        val at = order.indexOf(_index.value).coerceAtLeast(0)
        var next = at + delta
        if (next !in order.indices) {
            if (!wrap) return null
            next = (next + size) % size
        }
        return order[next]
    }

    private fun localUpNext(i: Int): List<UpNext> {
        val q = _queue.value
        if (order.size != q.size) order = makeOrder(q.size, i)
        val at = order.indexOf(i).coerceAtLeast(0)
        val after = order.drop(at + 1) + if (localRepeat == Repeat.ALL) order.take(at) else emptyList()
        return after.map { qi -> UpNext(q[qi].title, q[qi].artist, Art.Local(q[qi]), qi) }
    }

    private fun refreshUpNext() {
        val np = _nowPlaying.value ?: return
        if (np.fromPhone == null && _index.value >= 0) _nowPlaying.value = np.copy(upNext = localUpNext(_index.value))
    }

    @Synchronized
    private fun onEnded() {
        if (_phone.value != null) return // the phone decides what's next
        localFailures = 0
        // Normally the engine has gone on by itself ([upcoming]); this is when that couldn't start.
        if (localRepeat == Repeat.ONE) return startLocal(_index.value, 0, play = true)
        val i = step(+1, wrap = localRepeat == Repeat.ALL) ?: return
        startLocal(i, 0, play = true)
    }

    /** What the engine plays after the current song, without a gap. */
    @Synchronized
    private fun upcoming(): Upcoming? {
        if (_phone.value != null) {
            val up = remoteUpNext.firstOrNull()?.takeIf { autoAdvance && it.url.isNotBlank() } ?: return null
            return Upcoming(sourceFor(up), up.durationMs, RemoteNext(up))
        }
        if (_index.value < 0) return null
        val i = if (localRepeat == Repeat.ONE) _index.value else step(+1, wrap = localRepeat == Repeat.ALL) ?: return null
        val t = _queue.value.getOrNull(i) ?: return null
        return Upcoming(t.path, t.durationMs, LocalNext(i))
    }

    @Synchronized
    private fun onAdvanced(up: Upcoming) {
        // Another song picked just then: the engine plays that one already, and it is what shows.
        if (engine.state.value.source != up.source) return
        when (val tag = up.tag) {
            is LocalNext -> {
                val t = _queue.value.getOrNull(tag.index)?.takeIf { it.path == up.source && _phone.value == null } ?: return
                localFailures = 0
                _index.value = tag.index
                _nowPlaying.value = localNowPlaying(t, tag.index)
            }
            is RemoteNext -> {
                if (_phone.value == null) return
                if (remoteTrack?.id != tag.track.id) recoveries = 0
                remoteGeneration++
                broken = null
                remoteFromMs = 0
                remoteTrack = tag.track
                // The phone may have sent a new "up next" since the engine asked for this song.
                val inList = remoteUpNext.indexOfFirst { it.id == tag.track.id }
                remoteUpNext = remoteUpNext.drop(inList + 1)
                showRemote(tag.track)
                fetch()
                learnAbout(tag.track)
            }
        }
    }

    private fun localNowPlaying(t: LocalTrack, i: Int) = NowPlaying(
        key = t.path, title = t.title, artist = t.artist, album = t.album, durationMs = t.durationMs,
        art = Art.Local(t), quality = t.quality, fromPhone = null, upNext = localUpNext(i),
    )

    // ---- The phone's music (Harmony Connect) ----------------------------------

    @Synchronized
    override fun play(request: PlayRequest) {
        val t = request.track
        logger.info("phone: play ${t.id.take(24)} at ${request.positionMs} ms · playing=${request.playing} · followUp=${request.followUp} · next=${request.upNext.size} · crossfade=${request.crossfadeSeconds}")
        val same = _phone.value != null && remoteTrack?.id == t.id &&
            (broken != null || engine.state.value.status.let { it == EngineStatus.PLAYING || it == EngineStatus.PAUSED || it == EngineStatus.LOADING })
        if (_phone.value == null && _index.value >= 0 && engine.state.value.status.let { it == EngineStatus.PLAYING || it == EngineStatus.PAUSED }) localAtMs = engine.positionMs()
        _phone.value = request.phoneName
        autoAdvance = request.autoAdvance
        remoteShuffle = request.shuffle
        remoteRepeat = request.repeat
        remoteCrossfade = request.crossfadeSeconds
        applyCrossfade()
        publishModes()
        if (request.followUp && same) {
            // The phone catching up with what plays here, or a new "up next": carry on as is,
            // keeping what was learned about the song here.
            val known = remoteTrack
            remoteTrack = t.copy(
                durationMs = t.durationMs.takeIf { it > 0 } ?: known?.durationMs ?: 0,
                quality = t.quality ?: known?.quality,
            )
            remoteUpNext = request.upNext
            broken?.play = request.playing
            if (request.playing) engine.play() else engine.pause()
            remoteTrack?.let(::showRemote)
            fetch()
            return
        }
        if (request.followUp && remoteTrack?.id == t.id && engine.state.value.status == EngineStatus.ENDED) {
            // Only a new "up next" for a song that has finished here: nothing to restart.
            remoteUpNext = request.upNext
            showRemote(t)
            fetch()
            return
        }
        pending.clear()
        startRemote(t, request.upNext, request.positionMs, request.playing)
    }

    /**
     * Playing (or paused) from the phone over the network while the whole
     * song is already here: carry on from the copy, which no Wi-Fi drop or
     * sleeping phone can interrupt. True when it did.
     */
    private fun resumeFromCopy(): Boolean {
        val t = remoteTrack ?: return false
        val local = cache?.localFor(keyOf(t)) ?: return false
        val s = engine.state.value
        if (s.source == local || s.status != EngineStatus.PAUSED) return false
        engine.load(local, engine.positionMs(), play = true, s.durationMs.takeIf { it > 0 } ?: t.durationMs)
        return true
    }

    /** One of this computer's songs won't play (gone, broken): on to the next one, until nothing in the queue plays. */
    private fun onLocalError(source: String, message: String) {
        // Without a sound output no song plays: this one waits for the listener to press play.
        if (message.startsWith(com.harmony.desktop.engine.NO_OUTPUT)) return
        if (_queue.value.getOrNull(_index.value)?.path != source) return
        logger.info("a song won't play ($message)")
        if (++localFailures >= minOf(_queue.value.size, MAX_LOCAL_FAILURES)) return
        startLocal(step(+1, wrap = localRepeat == Repeat.ALL) ?: return, 0, play = true)
    }

    /**
     * A phone song broke off: start it again where it stopped, from the copy
     * if there is one. The tries are counted only while the phone answers;
     * while it doesn't, the song waits for it ([linkChanged]).
     */
    @Synchronized
    private fun onEngineError(source: String, at: Long, message: String) {
        if (_phone.value == null) return onLocalError(source, message)
        val t = remoteTrack ?: return
        if (message.startsWith(com.harmony.desktop.engine.NO_OUTPUT)) return
        // The song by id only: its address carries the phone's token.
        logger.info("phone song ${t.id.take(24)} broke off at $at ms (from ${if (source == t.url) "the phone" else "the copy here"})")
        val copy = cache?.localFor(keyOf(t))
        if (source != t.url && source != copy) return
        // The copy kept here wouldn't play: it goes (fetched once more), and the song carries on from the phone.
        if (copy != null && source == copy) cache?.corrupt(keyOf(t))
        // It got further since the last try: from there next, and after a good while the tries start over.
        if (at > remoteFromMs) broken = Broken(at, engine.wantsPlay)
        if (at > remoteFromMs + STEADY_MS) recoveries = 0
        if (!phoneAnswers) return
        if (recoveries >= MAX_RECOVERIES) {
            broken = null
            return
        }
        recoveries++
        val attempt = recoveries
        val generation = remoteGeneration
        Thread({
            Thread.sleep(RECOVERY_DELAY_MS * attempt)
            synchronized(this) {
                // Only if nothing else happened meanwhile.
                if (generation == remoteGeneration && remoteTrack?.id == t.id) retryRemote(broken?.play ?: engine.wantsPlay)
            }
        }, "harmony-recover").apply { isDaemon = true }.start()
    }

    /** Starts the phone's broken-off song again where it stopped. */
    private fun retryRemote(play: Boolean) {
        val t = remoteTrack ?: return
        if (engine.state.value.status != EngineStatus.ERROR) return
        val at = broken?.atMs ?: engine.positionMs()
        remoteFromMs = at
        engine.load(sourceFor(t), at, play, t.durationMs)
    }

    private fun startRemote(t: RemoteTrack, upNext: List<RemoteTrack>, positionMs: Long, play: Boolean) {
        if (remoteTrack?.id != t.id) recoveries = 0
        remoteGeneration++
        broken = null
        remoteFromMs = positionMs
        setAside = null
        remoteTrack = t
        remoteUpNext = upNext
        engine.load(sourceFor(t), positionMs, play, t.durationMs)
        showRemote(t)
        fetch()
        learnAbout(t)
    }

    /**
     * A phone song sent without its length (or quality): ask ffprobe, from the
     * copy if there is one, and fill them in, so the progress bar works and the
     * next song can be made ready in time.
     */
    private fun learnAbout(t: RemoteTrack) {
        if (t.durationMs > 0 && t.quality != null) return
        val source = sourceFor(t)
        val generation = remoteGeneration
        Thread({
            val probed = runCatching { com.harmony.desktop.library.Ffprobe.probe(source) }.getOrNull() ?: return@Thread
            synchronized(this) {
                val now = remoteTrack ?: return@synchronized
                if (generation != remoteGeneration || now.id != t.id) return@synchronized
                val better = now.copy(
                    durationMs = now.durationMs.takeIf { it > 0 } ?: probed.durationMs,
                    quality = now.quality ?: probed.quality,
                )
                remoteTrack = better
                engine.setDuration(engine.state.value.source ?: source, better.durationMs)
                showRemote(better)
            }
        }, "harmony-probe").apply { isDaemon = true }.start()
    }

    private fun showRemote(t: RemoteTrack) {
        val phone = _phone.value ?: return
        _nowPlaying.value = NowPlaying(
            key = "phone:" + t.id, title = t.title, artist = t.artist, album = t.album, durationMs = t.durationMs,
            art = t.artUrl?.let { Art.Url(it) }, quality = t.quality, fromPhone = phone,
            upNext = sharedUpNext(t) ?: remoteUpNext.map { UpNext(it.title, it.artist, it.artUrl?.let { u -> Art.Url(u) }, null) },
        )
    }

    /** "Up next" from the shared queue, when it is in step with the song the phone plays here; else null. */
    private fun sharedUpNext(t: RemoteTrack): List<UpNext>? {
        val q = shared ?: return null
        if (!q.isPlaying(t)) return null
        return upNextOf(q, remoteUpNext.associate { it.id to it.artUrl })
    }

    /** "Up next" from the shared queue when it follows the linked phone's song [key]; else null. */
    @Synchronized
    fun sharedUpNextFor(key: String): List<UpNext>? {
        val q = shared ?: return null
        if (q.current?.media?.contentKey != key) return null
        return upNextOf(q, emptyMap())
    }

    private fun upNextOf(q: com.harmony.core.remote.queue.QueueState, covers: Map<String, String?>): List<UpNext> =
        q.upcoming.take(SHARED_UP_NEXT).map { e ->
            val label = when {
                e.priority -> "Next up"
                e.origin == com.harmony.core.remote.queue.Origin.MANUAL -> "Queued"
                e.origin == com.harmony.core.remote.queue.Origin.AUTO && !e.pinned -> "Recommended"
                else -> null
            }
            UpNext(e.media.title, e.media.artist, covers[e.media.localId]?.let { Art.Url(it) }, null, label, e.id)
        }

    /** Sends an edit of the shared queue (set by the app while the shared queue is on). */
    @Volatile var onSharedEdit: ((com.harmony.core.remote.queue.QueueOp) -> Unit)? = null

    /** The phone plays this entry next. */
    fun sharedPlayNext(entryId: String) = sharedEdit { com.harmony.core.remote.queue.QueueOp.Move(entryId, null) }

    /** One place up (towards the song playing). */
    fun sharedMoveUp(entryId: String) = sharedEdit { q ->
        val up = q.upcoming
        val i = up.indexOfFirst { it.id == entryId }
        if (i <= 0) null else com.harmony.core.remote.queue.QueueOp.Move(entryId, up.getOrNull(i - 2)?.id)
    }

    /** One place down. */
    fun sharedMoveDown(entryId: String) = sharedEdit { q ->
        val up = q.upcoming
        val i = up.indexOfFirst { it.id == entryId }
        if (i < 0 || i >= up.lastIndex) null else com.harmony.core.remote.queue.QueueOp.Move(entryId, up[i + 1].id)
    }

    fun sharedRemove(entryId: String) = sharedEdit { com.harmony.core.remote.queue.QueueOp.Remove(listOf(entryId)) }

    /** The phone plays this entry now. */
    fun sharedPlay(entryId: String) = sharedEdit { com.harmony.core.remote.queue.QueueOp.SetCurrent(entryId) }

    /**
     * A song of this computer's library into the phone's queue (stage 6), as
     * the user's: [next] after the Play next run, else after the user's songs
     * and before Smart Shuffle's. The phone plays it from its own cache, or
     * this computer plays its own file while the phone plays here.
     */
    fun sharedAdd(track: LocalTrack, next: Boolean) = sharedEdit { _ ->
        val entry = pcEntry(track, next) ?: return@sharedEdit null
        if (next) com.harmony.core.remote.queue.QueueOp.PlayNext(listOf(entry)) else com.harmony.core.remote.queue.QueueOp.Add(listOf(entry))
    }

    /** Play a computer track on the linked phone without taking over its queue or copying it to Music. */
    @Synchronized
    fun playOnPhone(track: LocalTrack): Boolean {
        val q = shared ?: return false
        if (_phone.value != null || !followsLinked(q)) return false
        val send = onSharedEdit ?: return false
        val entry = pcEntry(track, next = true) ?: return false
        // Select the exact new entry, even if other songs have already been queued next.
        send(com.harmony.core.remote.queue.QueueOp.PlayNext(listOf(entry)))
        send(com.harmony.core.remote.queue.QueueOp.SetCurrent(entry.id))
        return true
    }

    private fun pcEntry(track: LocalTrack, next: Boolean): com.harmony.core.remote.queue.QueueEntry? {
        val me = pcId ?: return null
        val id = com.harmony.desktop.connect.PcMedia.idFor(track)
        return com.harmony.core.remote.queue.QueueEntry(
            java.util.UUID.randomUUID().toString(),
            com.harmony.core.remote.queue.MediaRef(
                contentKey = com.harmony.core.remote.Connect.pcKey(me, id),
                home = me,
                localId = id,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
            ),
            com.harmony.core.remote.queue.Origin.MANUAL,
            priority = next,
        )
    }

    /** Whether [sharedAdd] can go to a phone now: one plays here and the shared queue is in step with it. */
    fun canShareToPhone(): Boolean = synchronized(this) {
        val q = shared ?: return false
        if (pcId == null) return false
        val t = remoteTrack
        (_phone.value != null && t != null && q.isPlaying(t)) || followsLinked(q)
    }

    /** The shared queue follows the linked phone shown here (it plays itself, in its headphones). */
    private fun followsLinked(q: com.harmony.core.remote.queue.QueueState): Boolean {
        val key = linkedKey ?: return false
        return q.current?.media?.contentKey == key
    }

    @Synchronized
    private fun sharedEdit(make: (com.harmony.core.remote.queue.QueueState) -> com.harmony.core.remote.queue.QueueOp?) {
        val q = shared ?: return
        // Only while the shared queue is in step with a phone: one playing here, or one linked and shown.
        val t = remoteTrack
        val here = _phone.value != null && t != null && q.isPlaying(t)
        if (!here && !followsLinked(q)) return
        val op = make(q) ?: return
        onSharedEdit?.invoke(op)
    }

    /**
     * Whether the shared queue's current entry is the phone's song [t]: by
     * content key (the same for the phone's songs and this computer's), or by
     * the phone's id for phones that send no key.
     */
    private fun com.harmony.core.remote.queue.QueueState.isPlaying(t: RemoteTrack): Boolean {
        val media = current?.media ?: return false
        return if (t.key != null) media.contentKey == t.key else media.localId == t.id
    }

    /** The shared queue changed (null: switched off). */
    @Synchronized
    fun sharedQueue(state: com.harmony.core.remote.queue.QueueState?) {
        shared = state
        _sharedChanges.value = _sharedChanges.value + 1
        if (_phone.value != null) remoteTrack?.let(::showRemote)
    }

    /**
     * Our own file when the phone's song is one of this computer's (added to
     * the shared queue from here); else the fetched copy when it's complete,
     * else straight from the phone.
     */
    private fun sourceFor(t: RemoteTrack): String = ownFile(t)?.path ?: cache?.localFor(keyOf(t)) ?: t.url

    /** The file of [t] when it is this computer's own song. */
    private fun ownFile(t: RemoteTrack): java.io.File? {
        val id = pcId?.let { me -> t.key?.let { com.harmony.core.remote.Connect.pcSongOf(it, me) } } ?: return null
        return localFile(id)
    }

    /**
     * Which audio [t] is, for the cache: the phone's content key, the same in
     * every session; older phones send none, so their name and song id stand in.
     */
    private fun keyOf(t: RemoteTrack): String = t.key ?: ("phone:" + (_phone.value ?: setAside?.phone ?: "") + ":" + t.id)

    /**
     * Fetches the song playing, then the next, then the one or two after it
     * (those the phone shared), most urgent first; anything else stops.
     */
    private fun fetch() {
        val c = cache ?: return
        val t = remoteTrack ?: return c.want(emptyList())
        val ahead = if (autoAdvance) remoteUpNext.filter { it.url.isNotBlank() }.take(FETCH_AHEAD) else emptyList()
        // Our own songs are already here.
        val wants = (listOf(t) + ahead).mapIndexedNotNull { i, n -> if (ownFile(n) != null) null else CacheWant(keyOf(n), n.url, i) }
        c.want(wants)
    }

    @Synchronized
    override fun control(request: ControlRequest) {
        logger.info("phone: ${request.action.name.lowercase(java.util.Locale.ROOT)}${request.positionMs?.let { " at $it ms" } ?: ""} · engine ${engine.state.value.status}")
        if (_phone.value == null) {
            // The computer's own music took over; play on the phone brings its song back.
            val aside = setAside ?: return
            when (request.action) {
                ControlAction.PLAY -> {
                    _phone.value = aside.phone
                    autoAdvance = aside.autoAdvance
                    startRemote(aside.track, aside.upNext, request.positionMs ?: aside.positionMs, play = true)
                }
                ControlAction.SEEK -> request.positionMs?.let { setAside = aside.copy(positionMs = it) }
                else -> {}
            }
            return
        }
        when (request.action) {
            ControlAction.PLAY -> {
                broken?.play = true
                request.positionMs?.let { seek(it) }
                if (!resumeFromCopy()) engine.play()
            }
            ControlAction.PAUSE -> {
                broken?.play = false
                engine.pause()
                request.positionMs?.let { seek(it) }
            }
            ControlAction.SEEK -> request.positionMs?.let { seek(it) }
            ControlAction.STOP -> {
                leaveRemote()
                setAside = null
            }
        }
    }

    /** A phone set this computer's volume: the app's slider and number follow it. */
    @Volatile var onRemoteVolume: ((Float) -> Unit)? = null

    /** Only a phone calls this (through Connect); this computer's own changes use [setOutputVolume]. */
    override fun setVolume(volume: Float) {
        engine.volume = volume
        onRemoteVolume?.invoke(volume)
    }

    /** The sound only, for mute and the sleep timer's fade: the saved volume stays as it is. */
    fun setOutputVolume(volume: Float) {
        engine.volume = volume
    }

    /** The volume as set, which phones are told: the sound itself can be muted, or fading for the sleep timer. */
    @Volatile var setVolumeOf: () -> Float = { engine.volume }

    @Synchronized
    override fun status(): RemoteStatus {
        val volume = setVolumeOf()
        val track = remoteTrack
        if (_phone.value == null || track == null) {
            // The computer's own music took over: to the phone its song is paused, where it was.
            val aside = setAside
            if (aside != null) return RemoteStatus(RemoteState.PAUSED, aside.track.id, aside.positionMs, aside.track.durationMs, volume)
            return RemoteStatus(RemoteState.IDLE, volume = volume)
        }
        val s = engine.state.value
        val state = when (s.status) {
            EngineStatus.IDLE -> RemoteState.IDLE
            EngineStatus.LOADING -> RemoteState.LOADING
            EngineStatus.PLAYING -> RemoteState.PLAYING
            EngineStatus.PAUSED -> RemoteState.PAUSED
            EngineStatus.ENDED -> RemoteState.ENDED
            EngineStatus.ERROR -> broken?.let { if (it.play) RemoteState.LOADING else RemoteState.PAUSED } ?: RemoteState.ERROR
        }
        val requests = pending.toList()
        pending.clear()
        return RemoteStatus(state, track.id, engine.positionMs(), s.durationMs.takeIf { it > 0 } ?: track.durationMs, volume, s.error.takeIf { state == RemoteState.ERROR }, requests)
    }

    @Synchronized
    override fun disconnect(phoneName: String?) {
        if (_phone.value != null) leaveRemote()
        // The phone let go: nothing to bring back.
        setAside = null
    }

    @Synchronized
    private fun request(r: RemoteRequest) {
        if (phoneAnswers) pending += r
    }

    @Synchronized
    override fun linkChanged(link: PhoneLink) {
        val answers = link !is PhoneLink.Reconnecting
        if (answers == phoneAnswers) return
        phoneAnswers = answers
        // Pressed before it went quiet and not collected yet: stale by the time it's back.
        if (!answers) pending.clear()
        // Back again: a song that broke off meanwhile carries on.
        else if (broken != null) {
            recoveries = 0
            retryRemote(broken?.play ?: true)
        }
    }

    private fun leaveRemote() {
        val phone = _phone.value ?: return
        remoteGeneration++
        remoteTrack?.let { setAside = SetAside(phone, it, remoteUpNext, autoAdvance, engine.positionMs()) }
        engine.stop()
        remoteTrack = null
        broken = null
        remoteUpNext = emptyList()
        autoAdvance = false
        _phone.value = null
        remoteShuffle = null
        remoteRepeat = null
        remoteCrossfade = null
        applyCrossfade()
        publishModes()
        pending.clear()
        // The songs fetched stay for next time (the cache keeps itself within bounds); downloads stop.
        cache?.want(emptyList())
        _nowPlaying.value = _queue.value.getOrNull(_index.value)?.let { t -> localNowPlaying(t, _index.value) }
    }

    private companion object {
        /** Songs after the one playing fetched ahead of time. */
        const val FETCH_AHEAD = 3
        /** The shared queue can be long; the panel shows this much of it. */
        const val SHARED_UP_NEXT = 500
        const val RESTART_AFTER_MS = 3_000L
        const val MAX_RECOVERIES = 3
        const val RECOVERY_DELAY_MS = 1_500L
        /** Played this long without a break, a stream counts as working again: one that breaks every second or two must end in an error. */
        const val STEADY_MS = 5_000L
        const val MAX_LOCAL_FAILURES = 10
    }
}
