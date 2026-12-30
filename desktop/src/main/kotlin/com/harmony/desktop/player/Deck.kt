package com.harmony.desktop.player

import com.harmony.core.remote.LinkedPhone
import com.harmony.core.remote.RemoteRepeat
import com.harmony.desktop.connect.PhoneRemote
import com.harmony.desktop.engine.EngineStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * What the player bar and Now Playing show, and where their buttons go: this
 * computer's own player, or a phone that plays itself, linked here
 * ([PhoneRemote]).
 *
 * The phone shows when it is linked and this computer has nothing of its own
 * going: nothing loaded, or paused while the phone plays. Music started here
 * takes the screen back; the phone keeps playing in its headphones.
 */
class Deck(
    private val player: PlayerController,
    private val remote: PhoneRemote,
    scope: CoroutineScope,
) {
    enum class Source { COMPUTER, PHONE }

    private val pcPlaying = player.engineState.map { it.status == EngineStatus.PLAYING || it.status == EngineStatus.LOADING }

    val source: StateFlow<Source> = combine(player.nowPlaying, pcPlaying, remote.phone) { pc, playingHere, phone ->
        when {
            phone == null || phone.nowPlaying.track == null -> Source.COMPUTER
            pc == null -> Source.PHONE
            !playingHere && phone.nowPlaying.playing -> Source.PHONE
            else -> Source.COMPUTER
        }
    }.stateIn(scope, SharingStarted.Eagerly, Source.COMPUTER)

    val nowPlaying: StateFlow<NowPlaying?> = combine(source, player.nowPlaying, remote.phone, player.sharedChanges) { src, pc, phone, _ ->
        if (src == Source.PHONE && phone != null) phoneNowPlaying(phone) else pc.also { player.linkedKey = null }
    }.stateIn(scope, SharingStarted.Eagerly, player.nowPlaying.value)

    val playing: StateFlow<Boolean> = combine(source, pcPlaying, remote.phone) { src, here, phone ->
        if (src == Source.PHONE) phone?.nowPlaying?.playing == true else here
    }.stateIn(scope, SharingStarted.Eagerly, false)

    val shuffle: StateFlow<Boolean> = combine(source, player.shuffle, remote.phone) { src, here, phone ->
        if (src == Source.PHONE) phone?.nowPlaying?.shuffle == true else here
    }.stateIn(scope, SharingStarted.Eagerly, false)

    val repeat: StateFlow<Repeat> = combine(source, player.repeat, remote.phone) { src, here, phone ->
        if (src == Source.PHONE) when (phone?.nowPlaying?.repeat) {
            RemoteRepeat.ALL -> Repeat.ALL
            RemoteRepeat.ONE -> Repeat.ONE
            else -> Repeat.OFF
        } else here
    }.stateIn(scope, SharingStarted.Eagerly, Repeat.OFF)

    /** The linked phone's media volume (0..1) while shown, or null. */
    val phoneVolume: StateFlow<Float?> = combine(source, remote.phone) { src, phone ->
        if (src == Source.PHONE) phone?.nowPlaying?.volume else null
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val phoneShown get() = source.value == Source.PHONE

    fun positionMs(): Long = if (phoneShown) remote.positionMs() else player.positionMs()

    fun togglePlay() = if (phoneShown) remote.togglePlay() else player.togglePlay()

    /** Stop: this computer stops; a phone shown here is paused (it stays the phone's music). */
    fun stop() {
        if (!phoneShown) return player.stop()
        if (remote.phone.value?.nowPlaying?.playing == true) remote.togglePlay()
    }
    fun next() = if (phoneShown) remote.next() else player.next()
    fun previous() = if (phoneShown) remote.previous() else player.previous()
    fun seek(positionMs: Long) = if (phoneShown) remote.seek(positionMs) else player.seek(positionMs)
    fun seekBy(ms: Long) {
        val duration = nowPlaying.value?.durationMs?.takeIf { it > 0 } ?: return
        seek((positionMs() + ms).coerceIn(0, duration))
    }
    fun toggleShuffle() = if (phoneShown) remote.toggleShuffle() else player.toggleShuffle()
    fun cycleRepeat() = if (phoneShown) remote.cycleRepeat() else player.cycleRepeat()
    fun setPhoneVolume(volume: Float): Boolean = if (phoneShown) remote.setVolume(volume) else false
    fun playQueueItem(i: Int) {
        if (!phoneShown) player.playQueueItem(i)
    }

    /** The linked phone's song as the screens show it; "up next" from the shared queue when it follows the phone. */
    private fun phoneNowPlaying(phone: LinkedPhone): NowPlaying? {
        val t = phone.nowPlaying.track ?: return null
        val key = t.key ?: ("phone:" + t.id)
        player.linkedKey = key
        return NowPlaying(
            key = "link:$key",
            title = t.title,
            artist = t.artist,
            album = t.album,
            durationMs = phone.nowPlaying.durationMs.takeIf { it > 0 } ?: t.durationMs,
            art = t.artUrl?.let { Art.Url(it) },
            quality = t.quality,
            fromPhone = phone.phoneName,
            upNext = player.sharedUpNextFor(key).orEmpty(),
            onPhone = true,
        )
    }
}
