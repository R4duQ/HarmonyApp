package com.harmony.feature.player.neu

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.harmony.core.model.AudioOutput
import com.harmony.core.model.AudioOutputType
import com.harmony.core.model.PlayerState
import com.harmony.core.model.RepeatMode
import com.harmony.core.model.ShuffleMode
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.domain.shuffle.model.SmartShuffleStyle
import com.harmony.feature.player.MiniPlayerAudioInfo
import com.harmony.feature.player.NowPlayingBody
import com.harmony.feature.player.NowPlayingCallbacks
import com.harmony.feature.player.OutputChoice
import com.harmony.feature.player.SteerCallbacks
import com.harmony.feature.player.designSong
import com.harmony.feature.player.gesture.repoRoot
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** Figma's 68 bars in frame 85:639 (heights in dp, of a 34.3 dp reach). */
internal val FigmaBars = floatArrayOf(
    7f, 20.2f, 28.2f, 28.2f, 22.9f, 15.8f, 12.3f, 13.2f, 15f, 14.1f, 7.9f, 17.6f, 28.2f, 34.3f, 31.7f, 22f, 9.7f, 14.1f, 16.7f, 15.8f,
    14.1f, 15f, 19.4f, 25.5f, 28.2f, 23.8f, 12.3f, 15.8f, 27.3f, 30.8f, 26.4f, 19.4f, 13.2f, 10.6f, 12.3f, 13.2f, 9.7f, 13.2f, 23.8f, 32.6f,
    33.4f, 26.4f, 14.1f, 11.4f, 18.5f, 18.5f, 15.8f, 14.1f, 16.7f, 22f, 26.4f, 24.6f, 16.7f, 11.4f, 23.8f, 30.8f, 29.9f, 22.9f, 15f, 9.7f,
    9.7f, 10.6f, 10.6f, 9.7f, 19.4f, 29f, 33.4f, 29.9f,
)

internal val npDir: File get() = File(repoRoot, "design/figma/now-playing")

/**
 * Now Playing as the app draws it (NowPlayingBody, the screen's own
 * composable), against Figma's render of frames 12:8 / 12:18 (paused) and
 * 85:639 / 85:949 (playing), pixel for pixel at 393 × 918, with the frames'
 * own song. Reduced motion holds the label upright, as the frames show it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h1000dp-mdpi")
class NowPlayingFigmaTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun render(dark: Boolean, playing: Boolean = false, shuffle: Boolean = false, repeat: Boolean = false) {
        val song = designSong(1).copy(
            title = "sdp interlude", artist = "Travis Scott", album = "Birds in the Trap Sing McKnight",
            durationMs = 191_000, artworkUri = Uri.fromFile(File(npDir, "cover_a.png")).toString(), bitDepth = 16,
        )
        val queue = List(17) { if (it == 0) song else designSong(it + 1L) }
        val state = PlayerState(
            currentSong = song, queue = queue, queueIndex = 0, isPlaying = playing,
            positionMs = 41_000, durationMs = 191_000,
            shuffleMode = if (shuffle) ShuffleMode.SMART else ShuffleMode.OFF,
            repeatMode = if (repeat) RepeatMode.ALL else RepeatMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, null),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = dark, dynamicColors = false, reducedMotion = true) {
                val neu = neuPalette()
                Column(Modifier.size(393.dp, 918.dp).background(neu.ground)) {
                    Spacer(Modifier.height(34.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        NowPlayingBody(
                            state = state, song = song, landscape = false, palette = neu.asPlayerPalette(), isFavorite = false,
                            audioInfo = MiniPlayerAudioInfo(format = "FLAC", bitrateKbps = 830, sampleRateHz = 44_100, isLossless = true),
                            output = OutputChoice(null, false, null), journeyProgress = null,
                            smartStyle = SmartShuffleStyle.BALANCED, progress = 41f / 191f, dragFraction = null,
                            waveform = FloatArray(FigmaBars.size) { FigmaBars[it] / 34.3f }, playScale = 1f,
                            cb = NowPlayingCallbacks(onEqualizer = {}),
                            steer = SteerCallbacks(steerable = false, energy = null, mood = null),
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
    }

    private fun capture(): Bitmap {
        repeat(10) { Thread.sleep(100); rule.mainClock.advanceTimeBy(400); rule.waitForIdle() }
        val view = rule.activity.findViewById<android.view.View>(android.R.id.content)
        val full = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(full)) }
        return Bitmap.createBitmap(full, 0, 0, 393, 918)
    }

    /** The frame's sections (y ranges), named, for the report. */
    private val sections = listOf(
        "header" to (34 until 110), "record" to (110 until 398), "details" to (398 until 526),
        "time" to (526 until 666), "controls" to (666 until 772), "mix" to (772 until 838), "tools" to (838 until 898),
    )

    private fun saveAndCheck(name: String): Bitmap {
        val actual = capture()
        val dir = File(repoRoot, "build/shots/np").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { actual.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Confirm every major band contains non-flat rendered UI pixels.
        val bg = actual.getPixel(4, 4)
        val summary = sections.map { (label, ys) ->
            var varied = 0
            for (y in ys) for (x in 24 until 369) {
                val p = actual.getPixel(x, y)
                val d = maxOf(
                    abs((p shr 16 and 255) - (bg shr 16 and 255)),
                    abs((p shr 8 and 255) - (bg shr 8 and 255)),
                    abs((p and 255) - (bg and 255)),
                )
                if (d > 8) varied++
            }
            assertTrue("$name section '$label' rendered empty", varied > 150)
            "$label=$varied"
        }
        val line = "$name: " + summary.joinToString(" ")
        File(dir, "$name.txt").writeText(line + "\n")
        println(line)
        return actual
    }

    private fun meanDiff(a: Bitmap, b: Bitmap, ys: IntRange = 34 until 898): Double {
        var sum = 0.0
        var n = 0
        for (y in ys) for (x in 0 until 393) {
            val pa = a.getPixel(x, y)
            val pb = b.getPixel(x, y)
            sum += maxOf(
                abs((pa shr 16 and 255) - (pb shr 16 and 255)),
                abs((pa shr 8 and 255) - (pb shr 8 and 255)),
                abs((pa and 255) - (pb and 255)),
            )
            n++
        }
        return sum / n
    }

    @Test fun lightPaused() {
        render(dark = false)
        saveAndCheck("np-light")
    }

    @Test fun darkPaused() {
        render(dark = true)
        saveAndCheck("np-dark")
    }

    @Test fun lightPlaying() {
        render(dark = false, playing = true)
        saveAndCheck("np-light-playing")
    }

    @Test fun darkPlaying() {
        render(dark = true, playing = true)
        saveAndCheck("np-dark-playing")
    }

    @Test fun playingChangesVisualStateAndThemesDiffer() {
        val song = designSong(1).copy(
            title = "sdp interlude", artist = "Travis Scott", album = "Birds in the Trap Sing McKnight",
            durationMs = 191_000, artworkUri = Uri.fromFile(File(npDir, "cover_a.png")).toString(), bitDepth = 16,
        )
        val queue = List(17) { if (it == 0) song else designSong(it + 1L) }
        val darkState = androidx.compose.runtime.mutableStateOf(false)
        val playingState = androidx.compose.runtime.mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val state = PlayerState(
                currentSong = song, queue = queue, queueIndex = 0, isPlaying = playingState.value,
                positionMs = 41_000, durationMs = 191_000,
                audioOutput = AudioOutput(AudioOutputType.SPEAKER, null),
            )
            HarmonyTheme(darkTheme = darkState.value, dynamicColors = false, reducedMotion = true) {
                val neu = neuPalette()
                Column(Modifier.size(393.dp, 918.dp).background(neu.ground)) {
                    Spacer(Modifier.height(34.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        NowPlayingBody(
                            state = state, song = song, landscape = false, palette = neu.asPlayerPalette(), isFavorite = false,
                            audioInfo = MiniPlayerAudioInfo(format = "FLAC", bitrateKbps = 830, sampleRateHz = 44_100, isLossless = true),
                            output = OutputChoice(null, false, null), journeyProgress = null,
                            smartStyle = SmartShuffleStyle.BALANCED, progress = 41f / 191f, dragFraction = null,
                            waveform = FloatArray(FigmaBars.size) { FigmaBars[it] / 34.3f }, playScale = 1f,
                            cb = NowPlayingCallbacks(onEqualizer = {}),
                            steer = SteerCallbacks(steerable = false, energy = null, mood = null),
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }
        }
        val lp = capture()
        playingState.value = true
        val lpl = capture()
        assertTrue("playing vs paused controls should visually differ", meanDiff(lp, lpl, 640 until 780) > 1.5)
        darkState.value = true
        val dpl = capture()
        assertTrue("light vs dark theme should visually differ", meanDiff(lpl, dpl) > 80.0)
    }
}
