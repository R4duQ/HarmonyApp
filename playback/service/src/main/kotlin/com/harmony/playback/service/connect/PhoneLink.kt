package com.harmony.playback.service.connect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.harmony.core.media.artwork.ArtworkCache
import com.harmony.core.media.artwork.ArtworkProvider
import com.harmony.core.model.PlayerState
import com.harmony.core.model.RepeatMode
import com.harmony.core.model.ShuffleMode
import com.harmony.core.model.Song
import com.harmony.core.remote.ConnectClient
import com.harmony.core.remote.LinkAction
import com.harmony.core.remote.LinkCommand
import com.harmony.core.remote.PhoneLinkClient
import com.harmony.core.remote.PhoneNowPlaying
import com.harmony.core.remote.RemoteRepeat
import com.harmony.core.remote.RemoteTrack
import com.harmony.domain.playback.PairedComputer
import com.harmony.domain.playback.PhoneLinkController
import com.harmony.domain.playback.PhoneLinkStatus
import com.harmony.domain.playback.PlaybackController
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The phone link, the phone's side: while the phone plays (in the headphones,
 * on its speaker) near a paired computer running Harmony, that computer
 * shows what it plays, live, and its buttons steer it ([PhoneLinkClient]).
 *
 * It runs by itself: from when something plays until ten minutes into a
 * pause, unless it is switched off, the music plays on a computer (Connect
 * has that), or no computer is paired. It tries the paired computers where
 * they last were, looks for them on the network when they aren't there, and
 * waits longer between looks the longer they stay away.
 */
@Singleton
class PhoneLink @Inject constructor(
    @ApplicationContext private val context: Context,
    private val connect: ConnectSession,
    private val playback: PlaybackController,
    private val artworkCache: ArtworkCache,
    private val library: com.harmony.domain.library.repository.LibraryRepository,
) : PhoneLinkController {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    override val enabled: StateFlow<Boolean> = _enabled

    private val _status = MutableStateFlow<PhoneLinkStatus>(PhoneLinkStatus.Off)
    override val status: StateFlow<PhoneLinkStatus> = _status

    private val _volumeFeedback = MutableStateFlow<com.harmony.domain.playback.VolumeFeedback?>(null)
    override val volumeFeedback: StateFlow<com.harmony.domain.playback.VolumeFeedback?> = _volumeFeedback
    private val volumeSeq = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var lastRemoteVolumeAt = 0L
    @Volatile private var lastObservedVolume: Float = -1f

    /** The client of the link now (null: none), for the shared queue, which talks to the same computer. */
    private val _queueClient = MutableStateFlow<ConnectClient?>(null)
    val queueClient: StateFlow<ConnectClient?> = _queueClient

    /** Computers that answered "no such thing": an older Harmony, left alone until the app restarts. */
    private val unsupported = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The cover server for linked computers. */
    private val files = PhoneFileServer(context, connect.fileListener)

    /** The library as a linked computer lists it: the JSON served, its version, and the songs by id (for covers). */
    @Volatile private var libraryJson: ByteArray? = null
    @Volatile private var librarySongs: Map<Long, Song> = emptyMap()
    @Volatile private var offer: com.harmony.core.remote.LibraryOffer? = null

    /** Tells the link now running that something changed (the library's version). */
    @Volatile private var pokeLink: (() -> Unit)? = null

    /** Immutable snapshot + position anchor, updated atomically on the main thread and read by the sender thread. */
    private class AnchoredSnapshot(
        val nowPlaying: PhoneNowPlaying,
        val anchorMs: Long,
        val anchorAt: Long,
    )

    @Volatile private var anchored: AnchoredSnapshot? = null

    override fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        _enabled.value = on
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(scope: CoroutineScope) {
        // Awake while playing and for a while into a pause.
        val awake = playback.playerState
            .map { it.isPlaying }
            .distinctUntilChanged()
            .transformLatest { playing ->
                emit(true)
                if (!playing) {
                    delay(PAUSED_LINGER_MS)
                    emit(false)
                }
            }
        scope.launch {
            combine(
                _enabled,
                awake,
                playback.playerState.map { it.currentSong != null }.distinctUntilChanged(),
                connect.state.map { it.active != null }.distinctUntilChanged(),
            ) { on, up, loaded, onComputer -> on && up && loaded && !onComputer }
                .distinctUntilChanged()
                .collectLatest { want ->
                    if (want) run() else _status.value = PhoneLinkStatus.Off
                }
        }
    }

    /** Keeps a link to some paired computer for as long as it is wanted (cancelled when not). */
    private suspend fun run() {
        var wait = FIRST_RETRY_MS
        var lastLinked: String? = null
        try {
            while (true) {
                val computers = connect.paired().filter { it.id !in unsupported }
                if (computers.isEmpty()) {
                    _status.value = PhoneLinkStatus.Off
                    return
                }
                _status.value = PhoneLinkStatus.Searching
                // Prefer the cable over a saved Wi-Fi address, but never send a token
                // to a different computer plugged into the same USB port.
                val usb = withContext(Dispatchers.IO) { com.harmony.core.remote.Discovery.overUsb() }
                val order = computers.sortedWith(compareByDescending<PairedComputer> { it.id == usb?.id }.thenByDescending { it.id == lastLinked })
                var linked = false
                for (pc in order) {
                    val here = if (usb != null && usb.id == pc.id) pc.copy(host = usb.host, port = usb.port)
                        else withContext(Dispatchers.IO) { reach(pc) } ?: continue
                    if (link(here)) {
                        linked = true
                        lastLinked = here.id
                        wait = FIRST_RETRY_MS
                        break
                    }
                }
                if (!linked) {
                    _status.value = PhoneLinkStatus.Searching
                    delay(wait)
                    wait = (wait * 2).coerceAtMost(MAX_RETRY_MS)
                }
            }
        } finally {
            _status.value = PhoneLinkStatus.Off
            _queueClient.value = null
            withContext(NonCancellable + Dispatchers.IO) { files.stop() }
        }
    }

    /** [pc] where it answers: where it last was, or found again on the network; null when it isn't around. */
    private fun reach(pc: PairedComputer): PairedComputer? {
        if (answers(pc)) return pc
        val moved = connect.relocate(pc.id) ?: return null
        return moved.takeIf { answers(it) }
    }

    private fun answers(pc: PairedComputer): Boolean =
        runCatching { ConnectClient(pc.host, pc.port, timeoutMs = PROBE_MS).info().id == pc.id }.getOrDefault(false)

    /**
     * One link to [pc], until it ends. True when it got as far as linked
     * (the computer is there; look for it again at once when it drops).
     */
    private suspend fun link(pc: PairedComputer): Boolean = coroutineScope {
        val ended = CompletableDeferred<PhoneLinkClient.State>()
        val wasLinked = java.util.concurrent.atomic.AtomicBoolean(false)
        val host = withContext(Dispatchers.IO) { runCatching { localAddressToward(pc.host) }.getOrNull() } ?: return@coroutineScope false
        try {
            withContext(Dispatchers.IO) { files.start(pc.host) }
        } catch (e: IOException) {
            ConnectDiagnostics.log("link: couldn't start phone file server (${e.javaClass.simpleName})")
            return@coroutineScope false
        }
        // Scoped to this link (and its host/port) and bounded to match PhoneFileServer's LRU cap.
        val coverUrls = object : LinkedHashMap<Long, String?>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String?>?): Boolean =
                size > MAX_COVER_URLS
        }
        // The library for the computer's Phone pages: served from here, its version sent with what plays.
        files.library = { libraryJson }
        files.coverOf = { id -> librarySongs[id]?.let(::cover) }
        val libraryWatch = launch(Dispatchers.IO) {
            library.observeSongs().collectLatest { songs ->
                val rows = songs.map { it.toLibrarySong() }
                val lib = com.harmony.core.remote.PhoneLibrary(com.harmony.core.remote.PhoneLibrary.versionOf(rows), rows)
                libraryJson = lib.toJson().toByteArray(Charsets.UTF_8)
                librarySongs = songs.associateBy { it.id }
                offer = com.harmony.core.remote.LibraryOffer(lib.version, files.url(host, "/library"), files.url(host, "/libart/" + com.harmony.core.remote.LibraryOffer.ID_PLACEHOLDER))
                ConnectDiagnostics.log("link: library ${rows.size} songs, version ${lib.version}")
                pokeLink?.invoke()
            }
        }
        val client = ConnectClient(pc.host, pc.port, pc.token, session = java.util.UUID.randomUUID().toString())
        val link = PhoneLinkClient(
            client,
            snapshot = { current() },
            onCommand = { c ->
                launch(Dispatchers.Main.immediate) {
                    try {
                        act(c)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                }
            },
            onState = { s ->
                when (s) {
                    PhoneLinkClient.State.LINKED -> {
                        wasLinked.set(true)
                        _status.value = PhoneLinkStatus.Linked(pc.id, pc.name)
                        _queueClient.value = client
                    }
                    PhoneLinkClient.State.RECONNECTING -> _status.value = PhoneLinkStatus.Searching
                    PhoneLinkClient.State.UNSUPPORTED -> {
                        unsupported += pc.id
                        ended.complete(s)
                    }
                    PhoneLinkClient.State.LOST, PhoneLinkClient.State.REFUSED, PhoneLinkClient.State.CLOSED -> ended.complete(s)
                    PhoneLinkClient.State.CONNECTING -> Unit
                }
                ConnectDiagnostics.log("link ${pc.name}: ${s.name.lowercase(Locale.ROOT)}")
            },
            log = { ConnectDiagnostics.log(it) },
        )
        // Watch physical phone media volume keys while linked so the computer updates immediately.
        lastObservedVolume = readPhoneVolume()
        val volumeReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val stream = intent?.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, AudioManager.STREAM_MUSIC)
                    ?: AudioManager.STREAM_MUSIC
                if (stream != AudioManager.STREAM_MUSIC) return
                val vol = readPhoneVolume()
                if (kotlin.math.abs(vol - lastObservedVolume) < 0.005f) return
                lastObservedVolume = vol
                pokeLink?.invoke()
                val now = SystemClock.elapsedRealtime()
                if (now - lastRemoteVolumeAt >= REMOTE_VOLUME_SUPPRESS_MS) {
                    val pcName = (_status.value as? PhoneLinkStatus.Linked)?.computer ?: pc.name
                    _volumeFeedback.value = com.harmony.domain.playback.VolumeFeedback(
                        percent = Math.round(vol * 100f).coerceIn(0, 100),
                        targetName = pcName,
                        origin = com.harmony.domain.playback.VolumeOrigin.PHONE,
                        seq = volumeSeq.incrementAndGet(),
                    )
                }
            }
        }
        val volumeFilter = IntentFilter(VOLUME_CHANGED_ACTION)
        val receiverRegistered = runCatching {
            ContextCompat.registerReceiver(context, volumeReceiver, volumeFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
            true
        }.getOrDefault(false)

        // Keep the snapshot current and tell the computer about every change.
        val watcher = launch(Dispatchers.Main.immediate) {
            playback.playerState.collect { state ->
                update(state, host, coverUrls)
                link.poke()
            }
        }
        pokeLink = { link.poke() }
        link.start()
        try {
            ended.await()
        } finally {
            if (receiverRegistered) runCatching { context.unregisterReceiver(volumeReceiver) }
            _volumeFeedback.value = null
            watcher.cancel()
            libraryWatch.cancel()
            offer = null
            pokeLink = null
            anchored = null
            files.library = null
            files.coverOf = null
            _queueClient.value = null
            withContext(NonCancellable + Dispatchers.IO) {
                libraryWatch.join()
                libraryJson = null
                librarySongs = emptyMap()
                link.close()
            }
        }
        wasLinked.get()
    }

    /** The snapshot from the player, on the main thread; the cover is fetched off it and sent when ready. */
    private suspend fun update(state: PlayerState, host: String, coverUrls: MutableMap<Long, String?>) {
        val song = state.currentSong
        val art = song?.let { s ->
            if (coverUrls.containsKey(s.id)) {
                coverUrls[s.id]
            } else {
                withContext(Dispatchers.IO) {
                    runCatching { cover(s)?.let { files.shareCover(s.id.toString(), it, host) } }.getOrNull()
                }.also { coverUrls[s.id] = it }
            }
        }
        val posMs = connect.phonePositionMs() ?: state.positionMs
        val nowAt = SystemClock.elapsedRealtime()
        val duration = state.durationMs.takeIf { it > 0 } ?: song?.durationMs ?: 0L
        val np = PhoneNowPlaying(
            phoneName = connect.phoneName(),
            track = song?.let {
                RemoteTrack(
                    id = it.id.toString(), title = it.title, artist = it.artist, album = it.album,
                    durationMs = duration, url = "", artUrl = art, key = "dev:${connect.deviceId}:${it.id}",
                )
            },
            positionMs = posMs,
            durationMs = duration,
            playing = state.isPlaying,
            shuffle = state.shuffleMode != ShuffleMode.OFF,
            repeat = when (state.repeatMode) {
                RepeatMode.OFF -> RemoteRepeat.OFF
                RepeatMode.ALL -> RemoteRepeat.ALL
                RepeatMode.ONE -> RemoteRepeat.ONE
            },
            hasPrevious = true,
            hasNext = state.queueIndex < state.queue.lastIndex || state.repeatMode != RepeatMode.OFF,
        )
        anchored = AnchoredSnapshot(np, posMs, nowAt)
    }

    /** The snapshot with the position as it is now (called on the sender thread). */
    private fun current(): PhoneNowPlaying? {
        val snap = anchored ?: return null
        val np = snap.nowPlaying
        val moved = if (np.playing) SystemClock.elapsedRealtime() - snap.anchorAt else 0L
        val at = snap.anchorMs + moved.coerceAtLeast(0)
        return np.copy(
            positionMs = if (np.durationMs > 0) at.coerceAtMost(np.durationMs) else at,
            library = offer,
            volume = readPhoneVolume(),
        )
    }

    /** A press on the computer, done as the phone's own buttons do it (main thread). */
    private suspend fun act(c: LinkCommand) {
        when (c.action) {
            LinkAction.PLAY -> playback.play()
            LinkAction.PAUSE -> playback.pause()
            LinkAction.NEXT -> playback.skipToNext()
            LinkAction.PREVIOUS -> playback.skipToPrevious()
            LinkAction.SEEK -> c.positionMs?.let { playback.seekTo(it.coerceAtLeast(0)) }
            LinkAction.SHUFFLE -> connect.requestShuffle()
            LinkAction.REPEAT -> playback.setRepeatMode(
                when (playback.playerState.value.repeatMode) {
                    RepeatMode.OFF -> RepeatMode.ALL
                    RepeatMode.ALL -> RepeatMode.ONE
                    RepeatMode.ONE -> RepeatMode.OFF
                },
            )
            // From the phone's library on the computer.
            LinkAction.PLAY_SONGS -> {
                val songs = songsInOrder(c.songIds)
                if (songs.isEmpty()) return
                val start = c.songIds.getOrNull(c.index ?: 0)?.let { id -> songs.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: 0
                playback.setQueue(songs, start, playWhenReady = true)
            }
            // Play next goes after the Play next songs already there, so several keep their order.
            LinkAction.PLAY_NEXT -> songsInOrder(c.songIds).forEach { playback.addNext(it) }
            LinkAction.ADD_TO_QUEUE -> songsInOrder(c.songIds).takeIf { it.isNotEmpty() }?.let { playback.addToQueueAll(it) }
            LinkAction.VOLUME -> c.volume?.let { v ->
                lastRemoteVolumeAt = SystemClock.elapsedRealtime()
                val actual = writePhoneVolume(v)
                lastObservedVolume = actual
                val pcName = (_status.value as? PhoneLinkStatus.Linked)?.computer ?: "PC"
                _volumeFeedback.value = com.harmony.domain.playback.VolumeFeedback(
                    percent = Math.round(actual * 100f).coerceIn(0, 100),
                    targetName = pcName,
                    origin = com.harmony.domain.playback.VolumeOrigin.COMPUTER,
                    seq = volumeSeq.incrementAndGet(),
                )
                pokeLink?.invoke()
            }
        }
    }

    private fun readPhoneVolume(): Float {
        val am = context.getSystemService(AudioManager::class.java) ?: return 1f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    }

    private fun writePhoneVolume(volume: Float): Float {
        val am = context.getSystemService(AudioManager::class.java) ?: return volume.coerceIn(0f, 1f)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val step = Math.round(volume.coerceIn(0f, 1f) * max).coerceIn(0, max)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
        return step.toFloat() / max.toFloat()
    }

    /** The library's songs of [ids], in that order (ones gone from the library left out). */
    private suspend fun songsInOrder(ids: List<Long>): List<Song> {
        if (ids.isEmpty()) return emptyList()
        val found = withContext(Dispatchers.IO) { library.songsByIds(ids) }.associateBy { it.id }
        return ids.mapNotNull { found[it] }
    }

    /** A song as the computer's Phone pages list it. */
    private fun Song.toLibrarySong() = com.harmony.core.remote.LibrarySong(
        id = id, title = title, artist = artist, album = album, albumArtist = albumArtist, albumId = albumId,
        durationMs = durationMs, track = trackNumber, disc = discNumber, year = year,
        hasArt = artworkUri != null, quality = qualityOf(this),
    )

    /** "FLAC 24/96", "MP3 320", from the file's extension and what the scan read. */
    private fun qualityOf(s: Song): String? {
        val ext = s.uri.substringAfterLast('.', "").substringBefore('?').uppercase(Locale.ROOT).takeIf { it.length in 2..4 } ?: return null
        val rate = s.sampleRateHz?.takeIf { it > 0 }?.let { hz -> if (hz % 1000 == 0) "${hz / 1000}" else "%.1f".format(Locale.ROOT, hz / 1000.0) }
        return when {
            ext in LOSSLESS && s.bitDepth != null && rate != null -> "$ext ${s.bitDepth}/$rate"
            s.bitrateKbps != null && ext !in LOSSLESS -> "$ext ${s.bitrateKbps}"
            else -> ext
        }
    }

    /** The song's cover, at most 640 px, as the Connect session sends it. */
    private fun cover(song: Song): ByteArray? {
        val uri = song.artworkUri?.toUri() ?: return coverInside(song.uri.toUri())
        if (uri.authority == ArtworkProvider.AUTHORITY) {
            artworkCache.bytes(song.id, maxSize = 640, userArtwork = uri.getQueryParameter("user") == "true")?.let { return it }
        }
        return runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            ?.takeIf { it.size in 1..MAX_COVER_BYTES }
    }

    private companion object {
        const val PREFS = "harmony_phone_link"
        const val KEY_ENABLED = "enabled"
        /** The link stays this long into a pause (the computer keeps showing the song, and can play it). */
        const val PAUSED_LINGER_MS = 10 * 60 * 1000L
        const val PROBE_MS = 1_500
        const val FIRST_RETRY_MS = 5_000L
        const val MAX_RETRY_MS = 60_000L
        const val MAX_COVER_BYTES = 2_000_000
        const val MAX_COVER_URLS = 48
        const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        const val REMOTE_VOLUME_SUPPRESS_MS = 600L
        val LOSSLESS = setOf("FLAC", "WAV", "ALAC", "AIFF", "APE", "WV")
    }
}
