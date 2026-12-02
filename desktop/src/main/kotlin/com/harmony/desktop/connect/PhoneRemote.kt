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
) {
    /** Set by the app: where the presses go (the link's routes on this computer). */
    @Volatile var links: PhoneLinks? = null

    private val _phone = MutableStateFlow<LinkedPhone?>(null)

    /** The linked phone as the screen shows it; null when none is linked. */
    val phone: StateFlow<LinkedPhone?> = _phone.asStateFlow()

    /** After play or pause here, the play state the phone is expected to come back with, and until when. */
    @Volatile private var expectPlaying: Boolean? = null
    @Volatile private var expectUntil = 0L

    /**
     * The phone said what it plays, or went away (from the link's threads).
     * Word sent before a play or pause here reached the phone can arrive just
     * after it; for a moment that word doesn't undo the press on screen.
     */
    fun changed(linked: LinkedPhone?) {
        val expected = expectPlaying
        if (linked != null && expected != null && clock() < expectUntil && linked.nowPlaying.playing != expected) return
        if (linked == null || linked.nowPlaying.playing == expected) expectPlaying = null
        _phone.value = linked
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

    private fun send(action: LinkAction, positionMs: Long? = null): Boolean = links?.send(action, positionMs) == true

    private companion object {
        /** How long a press here outweighs the phone's older word. */
        const val EXPECT_MS = 1_500L
    }
}
