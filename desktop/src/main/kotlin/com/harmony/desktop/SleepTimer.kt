package com.harmony.desktop

import com.harmony.desktop.engine.EngineStatus
import com.harmony.desktop.player.Deck
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The sleep timer (Figma "Volume and sound"): stops the music after a while,
 * at the end of the song, or at the end of the album. A timed stop fades out
 * over its last ten seconds, then puts the volume back for next time.
 */
class SleepTimer(private val app: DesktopApp) {
    sealed interface Mode {
        data object Off : Mode
        data class At(val atMs: Long, val minutes: Int) : Mode
        data object EndOfTrack : Mode
        data object EndOfAlbum : Mode
    }

    private val _mode = MutableStateFlow<Mode>(Mode.Off)
    val mode: StateFlow<Mode> = _mode.asStateFlow()
    private var job: Job? = null

    fun set(mode: Mode) {
        job?.cancel()
        _mode.value = mode
        job = when (mode) {
            Mode.Off -> null
            is Mode.At -> app.scope.launch {
                val fade = 10_000L
                delay((mode.atMs - System.currentTimeMillis() - fade).coerceAtLeast(0))
                val startVolume = if (app.muted.value) 0f else app.settingsFlow.value.volume
                val steps = 40
                var faded = false
                try {
                    for (i in 1..steps) {
                        faded = true
                        app.player.setOutputVolume(startVolume * (1f - i.toFloat() / steps))
                        delay(fade / steps)
                    }
                    stop()
                } finally {
                    if (faded) {
                        withContext(NonCancellable) {
                            app.player.setOutputVolume(if (app.muted.value) 0f else app.settingsFlow.value.volume)
                        }
                    }
                }
            }
            Mode.EndOfTrack -> app.scope.launch {
                val trackChanged = app.deck.nowPlaying.map { it?.key }.distinctUntilChanged().drop(1).map { true }
                val ended = awaitEndOfPlayback().map { false }
                if (merge(trackChanged, ended).first()) stop() else _mode.value = Mode.Off
            }
            Mode.EndOfAlbum -> app.scope.launch {
                val albumChanged = app.deck.nowPlaying.map { it?.album }.distinctUntilChanged().drop(1).map { true }
                val ended = awaitEndOfPlayback().map { false }
                if (merge(albumChanged, ended).first()) stop() else _mode.value = Mode.Off
            }
        }
    }

    private fun awaitEndOfPlayback(): Flow<Unit> = app.engine.state
        .map { it.status }
        .distinctUntilChanged()
        .drop(1)
        .filter { (it == EngineStatus.ENDED || it == EngineStatus.IDLE) && app.deck.source.value == Deck.Source.COMPUTER }
        .transform {
            // Give PlayerController.onEnded() a moment in case it immediately loads the next track.
            delay(100)
            val cur = app.engine.state.value.status
            if ((cur == EngineStatus.ENDED || cur == EngineStatus.IDLE) && app.deck.source.value == Deck.Source.COMPUTER) {
                emit(Unit)
            }
        }

    private fun stop() {
        if (app.deck.playing.value) app.deck.togglePlay()
        _mode.value = Mode.Off
    }
}
