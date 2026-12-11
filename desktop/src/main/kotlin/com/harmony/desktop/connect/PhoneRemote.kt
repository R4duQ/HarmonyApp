package com.harmony.desktop.connect

import com.harmony.core.remote.LinkAction
import com.harmony.core.remote.LinkedPhone
import com.harmony.core.remote.PhoneLinks
import com.harmony.core.remote.RemoteRepeat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A phone that plays itself, linked to this computer ([PhoneLinks]): what it
 * plays, and its buttons here. A press shows at once (the play button turns,
 * the bar jumps to where it was dragged), and the phone's next word, a
 * moment later, confirms it or puts it right.
 */
class PhoneRemote(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** Fetches a phone's library from where it offers it (a plain HTTP GET; replaced in tests). */
    private val fetchLibrary: (com.harmony.core.remote.LibraryOffer) -> com.harmony.core.remote.PhoneLibrary = { com.harmony.core.remote.LibraryFetch.get(it.url) },
    private val log: (String) -> Unit = {},
) {
    /**
     * The phone's library as the Phone pages show it: kept when the phone
     * goes away (shown, but nothing plays from it until it's back).
     */
    data class Library(
        val phoneName: String,
        val library: com.harmony.core.remote.PhoneLibrary,
        /** Where its covers are (null: none, the phone is away). */
        val offer: com.harmony.core.remote.LibraryOffer?,
        val linked: Boolean,
    ) {
        fun artUrl(song: com.harmony.core.remote.LibrarySong): String? = if (song.hasArt) offer?.artUrl(song.id) else null
    }

    private val _library = MutableStateFlow<Library?>(null)
    val library: StateFlow<Library?> = _library.asStateFlow()

    private val _libraryLoading = MutableStateFlow(false)
    val libraryLoading: StateFlow<Boolean> = _libraryLoading.asStateFlow()

    private val fetcher = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "harmony-phone-library").apply { isDaemon = true } }
    private val libraryLock = Any()
    private var currentLinked: LinkedPhone? = null
    private var fetching: String? = null
    private var failedVersion: String? = null
    private var failedAttempts = 0
    private var retryAfterMs = 0L

    /** The phone's word about its library: fetch it again only when its version changed. */
    private fun libraryWord(linked: LinkedPhone?) {
        val offerToFetch: com.harmony.core.remote.LibraryOffer
        synchronized(libraryLock) {
            currentLinked = linked
            if (linked == null) {
                _library.value = _library.value?.copy(linked = false, offer = null)
                failedVersion = null
                failedAttempts = 0
                retryAfterMs = 0L
                return
            }
            val offer = linked.nowPlaying.library ?: return
            val have = _library.value
            if (have != null && have.library.version == offer.version) {
                if (have.offer != offer || !have.linked || have.phoneName != linked.phoneName) {
                    _library.value = have.copy(offer = offer, linked = true, phoneName = linked.phoneName)
                }
                failedVersion = null
                failedAttempts = 0
                retryAfterMs = 0L
                return
            }
            if (fetching == offer.version) return
            if (failedVersion == offer.version && clock() < retryAfterMs) return
            fetching = offer.version
            _libraryLoading.value = true
            offerToFetch = offer
        }
        fetcher.execute {
            val result = runCatching { fetchLibrary(offerToFetch) }
            synchronized(libraryLock) {
                if (fetching == offerToFetch.version) {
                    fetching = null
                    _libraryLoading.value = false
                }
                result
                    .onSuccess { lib ->
                        log("phone library: ${lib.songs.size} songs, version ${lib.version}")
                        failedVersion = null
                        failedAttempts = 0
                        retryAfterMs = 0L
                        val stillLinked = currentLinked
                        if (stillLinked != null && stillLinked.nowPlaying.library == offerToFetch) {
                            _library.value = Library(stillLinked.phoneName, lib, offerToFetch, linked = true)
                        }
                    }
                    .onFailure {
                        log("phone library: couldn't fetch (${it.message})")
                        if (failedVersion == offerToFetch.version) {
                            failedAttempts++
                        } else {
                            failedVersion = offerToFetch.version
                            failedAttempts = 1
                        }
                        val shift = (failedAttempts - 1).coerceAtMost(5)
                        val delayMs = (RETRY_BASE_MS shl shift).coerceAtMost(RETRY_MAX_MS)
                        retryAfterMs = clock() + delayMs
                    }
            }
        }
    }
    /** Set by the app: where the presses go (the link's routes on this computer). */
    @Volatile var links: PhoneLinks? = null

    private val _phone = MutableStateFlow<LinkedPhone?>(null)

    /** The linked phone as the screen shows it; null when none is linked. */
    val phone: StateFlow<LinkedPhone?> = _phone.asStateFlow()

    /** Called when the linked phone reports a new volume from the phone itself. */
    @Volatile var onPhoneVolume: ((phoneName: String, volume: Float) -> Unit)? = null

    /** After play or pause here, the play state the phone is expected to come back with, and until when. */
    @Volatile private var expectPlaying: Boolean? = null
    @Volatile private var expectUntil = 0L
    @Volatile private var expectVolume: Float? = null
    @Volatile private var expectVolumeUntil = 0L

    /**
     * The phone said what it plays, or went away (from the link's threads).
     * Word sent before a play or pause here reached the phone can arrive just
     * after it; for a moment that word doesn't undo the press on screen.
     */
    fun changed(linked: LinkedPhone?) {
        libraryWord(linked)
        val now = clock()
        val expected = expectPlaying
        if (linked != null && expected != null && now < expectUntil && linked.nowPlaying.playing != expected) return
        if (linked == null || linked.nowPlaying.playing == expected) expectPlaying = null

        val prev = _phone.value
        var next = linked
        val expVol = expectVolume
        val wasExpectingVolume = expVol != null
        if (next != null && expVol != null) {
            val reported = next.nowPlaying.volume
            if (now < expectVolumeUntil && reported != null && kotlin.math.abs(reported - expVol) > 0.05f) {
                next = next.copy(nowPlaying = next.nowPlaying.copy(volume = expVol))
            } else {
                expectVolume = null
            }
        } else if (next == null) {
            expectVolume = null
        }

        val reportedVol = next?.nowPlaying?.volume
        val prevVol = prev?.nowPlaying?.volume
        if (next != null && reportedVol != null && prev != null && prev.token == next.token && prevVol != null &&
            kotlin.math.abs(reportedVol - prevVol) > 0.015f && !wasExpectingVolume && expectVolume == null
        ) {
            onPhoneVolume?.invoke(next.phoneName, reportedVol)
        }
        _phone.value = next
    }

    /** Where the phone's song is now. */
    fun positionMs(): Long = _phone.value?.positionAt(clock()) ?: 0

    fun togglePlay() {
        val p = _phone.value ?: return
        val play = !p.nowPlaying.playing
        if (!send(if (play) LinkAction.PLAY else LinkAction.PAUSE)) return
        val now = clock()
        expectPlaying = play
        expectUntil = now + EXPECT_MS
        _phone.value = p.copy(nowPlaying = p.nowPlaying.copy(playing = play, positionMs = p.positionAt(now)), receivedAt = now)
    }

    fun next() {
        send(LinkAction.NEXT)
    }

    fun previous() {
        send(LinkAction.PREVIOUS)
    }

    fun seek(positionMs: Long) {
        val p = _phone.value ?: return
        val to = positionMs.coerceIn(0, p.nowPlaying.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (!send(LinkAction.SEEK, to)) return
        _phone.value = p.copy(nowPlaying = p.nowPlaying.copy(positionMs = to), receivedAt = clock())
    }

    fun toggleShuffle() {
        val p = _phone.value ?: return
        if (!send(LinkAction.SHUFFLE)) return
        _phone.value = p.copy(nowPlaying = p.nowPlaying.copy(shuffle = !p.nowPlaying.shuffle))
    }

    fun cycleRepeat() {
        val p = _phone.value ?: return
        if (!send(LinkAction.REPEAT)) return
        val next = when (p.nowPlaying.repeat) {
            RemoteRepeat.OFF -> RemoteRepeat.ALL
            RemoteRepeat.ALL -> RemoteRepeat.ONE
            RemoteRepeat.ONE -> RemoteRepeat.OFF
        }
        _phone.value = p.copy(nowPlaying = p.nowPlaying.copy(repeat = next))
    }

    /** Plays [ids] of the phone's library on the phone, from [index] (the list is its queue). */
    fun playSongs(ids: List<Long>, index: Int): Boolean = send(LinkAction.PLAY_SONGS, songIds = ids, index = index)

    /** The phone plays these next. */
    fun playNext(ids: List<Long>): Boolean = send(LinkAction.PLAY_NEXT, songIds = ids)

    /** Into the phone's queue, at its end. */
    fun addToQueue(ids: List<Long>): Boolean = send(LinkAction.ADD_TO_QUEUE, songIds = ids)

    /** Sets the linked phone's media volume (0..1). */
    fun setVolume(volume: Float): Boolean {
        val p = _phone.value ?: return false
        val clamped = volume.coerceIn(0f, 1f)
        if (!send(LinkAction.VOLUME, volume = clamped)) return false
        val now = clock()
        expectVolume = clamped
        expectVolumeUntil = now + EXPECT_MS
        _phone.value = p.copy(nowPlaying = p.nowPlaying.copy(volume = clamped))
        return true
    }

    private fun send(
        action: LinkAction,
        positionMs: Long? = null,
        songIds: List<Long> = emptyList(),
        index: Int? = null,
        volume: Float? = null,
    ): Boolean = links?.send(action, positionMs, songIds, index, volume) == true

    private companion object {
        /** How long a press here outweighs the phone's older word. */
        const val EXPECT_MS = 1_500L
        const val RETRY_BASE_MS = 2_000L
        const val RETRY_MAX_MS = 60_000L
    }
}
