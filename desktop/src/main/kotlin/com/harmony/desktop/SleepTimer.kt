package com.harmony.desktop

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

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
                val volume = app.settingsFlow.value.volume
                val steps = 40
                for (i in 1..steps) {
                    app.player.setVolume(volume * (1f - i.toFloat() / steps))
                    delay(fade / steps)
                }
                stop()
                app.player.setVolume(volume)
            }
            Mode.EndOfTrack -> app.scope.launch {
                app.deck.nowPlaying.map { it?.key }.distinctUntilChanged().drop(1).first()
                stop()
            }
            Mode.EndOfAlbum -> app.scope.launch {
                app.deck.nowPlaying.map { it?.album }.distinctUntilChanged().drop(1).first()
                stop()
            }
        }
    }

    private fun stop() {
        if (app.deck.playing.value) app.deck.togglePlay()
        _mode.value = Mode.Off
    }
}
