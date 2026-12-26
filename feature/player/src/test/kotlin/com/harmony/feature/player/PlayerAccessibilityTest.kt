package com.harmony.feature.player

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.harmony.feature.player.neu.NeuPlayButton
import com.harmony.feature.player.neu.neuPalette
import com.harmony.core.model.AudioOutput
import com.harmony.core.model.AudioOutputType
import com.harmony.core.model.PlayerState
import com.harmony.core.model.RepeatMode
import com.harmony.core.model.ShuffleMode
import com.harmony.core.ui.theme.HarmonyTheme
import com.harmony.domain.shuffle.model.SmartShuffleStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Accessibility review A3, A8, A9: the mini player is one item with its
 * actions, and the record answers taps and screen-reader actions, so no
 * gesture is the only way to play, pause or change the song.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w392dp-h850dp-xhdpi")
class PlayerAccessibilityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val log = mutableListOf<String>()
    private val song = designSong(1)

    @Test fun theMiniPlayerIsOneItemWithItsActions() {
        rule.setContent {
            HarmonyTheme(darkTheme = false, dynamicColors = false, reducedMotion = true) {
                MiniPlayerCard(
                    MiniPlayerUi(song, isPlaying = true, positionMs = 10_000, durationMs = 100_000, shuffleOn = false,
                        repeatMode = RepeatMode.OFF, deviceLabel = "Phone", deviceIcon = Icons.Rounded.Headphones, upNext = emptyList()),
                    MiniPlayerActions(
                        onExpand = { log += "open" }, onPlayPause = { log += "play" },
                        onNext = { log += "next" }, onPrevious = { log += "previous" },
                    ),
                )
            }
        }
        val card = rule.onNodeWithTag(MiniPlayerTags.CARD).fetchSemanticsNode()
        val description = card.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].joinToString()
        assertTrue(description, description.startsWith("Now playing: ${song.title}, by ${song.artist}"))
        val actions = card.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf("Pause", "Next song", "Previous song"), actions.map { it.label })
        actions.forEach { it.action() }
        rule.onNodeWithTag(MiniPlayerTags.CARD).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("play", "next", "previous", "open"), log)
    }

    @Test fun theRecordPlaysPausesAndSkips() {
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = 0, durationMs = song.durationMs, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        // The waveform listens to live audio forever; the clock is moved by hand.
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = false, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 0f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(
                            onPlayPause = { log += "play" }, onNext = { log += "next" },
                            onPrevious = { log += "previous" }, onQueue = { log += "queue" },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        val record = rule.onNodeWithContentDescription("Cover of ${song.album}")
        record.performClick()
        // Allow the standard double-tap disambiguation window to settle under manual clock.
        rule.mainClock.advanceTimeBy(400)
        record.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().forEach { it.action() }
        assertEquals(listOf("play", "next", "previous", "queue"), log)
    }

    @Test fun elapsedCardIsRemovedAndVinylArcScrubsFullTrack() {
        val scrubbed = mutableListOf<Float>()
        val coverEvents = mutableListOf<String>()
        var committed: Float? = null
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = false,
            positionMs = 30_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = false, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = MiniPlayerAudioInfo(format = "FLAC", bitrateKbps = 920, sampleRateHz = 44_100, isLossless = true),
                        output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 30f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(
                            onPlayPause = { coverEvents += "play" },
                            onNext = { coverEvents += "next" },
                            onPrevious = { coverEvents += "previous" },
                            onScrub = { scrubbed += it },
                            onScrubFinished = { committed = it },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText("ELAPSED").assertDoesNotExist()
        val scrubZone = rule.onNodeWithContentDescription("Playback position")
        scrubZone.assertExists()
        scrubZone.performTouchInput {
            // Hold steady on the vinyl for 1s to arm scrubbing, then sweep down the full arc.
            down(Offset(right * 0.72f, bottom * 0.12f))
            advanceEventTime(1_050L)
            moveTo(Offset(right * 0.72f, bottom * 0.50f), delayMillis = 120L)
            moveTo(Offset(right * 0.72f, bottom * 0.88f), delayMillis = 120L)
            up()
        }
        rule.mainClock.advanceTimeBy(500)
        assertTrue("Expected scrub events during vinyl drag", scrubbed.isNotEmpty())
        assertTrue("Expected starting scrub near beginning (<0.25), got ${scrubbed.first()}", scrubbed.first() < 0.25f)
        assertTrue("Expected ending commit near end (>0.75), got $committed", (committed ?: 0f) > 0.75f)
        assertTrue("Vinyl scrub must never trigger cover actions, got $coverEvents", coverEvents.isEmpty())
    }

    @Test fun coverSwipeRightSkipsNextAndLeftReplaysOrGoesPreviousWithoutScrubbing() {
        val actions = mutableListOf<String>()
        val scrubbed = mutableListOf<Float>()
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = 12_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = false, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = MiniPlayerAudioInfo(format = "FLAC", bitrateKbps = 920, sampleRateHz = 44_100, isLossless = true),
                        output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 12f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(
                            onNext = { actions += "next" },
                            onPrevious = { actions += "previous" },
                            onScrub = { scrubbed += it },
                            onScrubFinished = { scrubbed += it },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        val cover = rule.onNodeWithContentDescription("Cover of ${song.album}")
        // Swipe RIGHT on the album sleeve -> next song.
        cover.performTouchInput {
            swipe(
                start = Offset(width * 0.16f, centerY),
                end = Offset(width * 0.58f, centerY),
                durationMillis = 200,
            )
        }
        rule.mainClock.advanceTimeBy(400)
        assertEquals(listOf("next"), actions)
        assertTrue("Cover swipe right must not scrub vinyl, got $scrubbed", scrubbed.isEmpty())

        // Swipe LEFT on the album sleeve -> replay (>5s) or previous (<=5s).
        cover.performTouchInput {
            swipe(
                start = Offset(width * 0.58f, centerY),
                end = Offset(width * 0.16f, centerY),
                durationMillis = 200,
            )
        }
        rule.mainClock.advanceTimeBy(400)
        assertEquals(listOf("next", "previous"), actions)
        assertTrue("Cover swipe left must not scrub vinyl, got $scrubbed", scrubbed.isEmpty())
    }

    @Test fun quickSwipeOnVinylDoesNotScrubAndSkipsTrackInstead() {
        val actions = mutableListOf<String>()
        val scrubbed = mutableListOf<Float>()
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = 12_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = false, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = MiniPlayerAudioInfo(format = "FLAC", bitrateKbps = 920, sampleRateHz = 44_100, isLossless = true),
                        output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 12f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(
                            onNext = { actions += "next" },
                            onPrevious = { actions += "previous" },
                            onScrub = { scrubbed += it },
                            onScrubFinished = { scrubbed += it },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)

        // 1. Quick vertical drag on the vinyl zone without holding 1s must NOT scrub.
        val scrubZone = rule.onNodeWithContentDescription("Playback position")
        scrubZone.performTouchInput {
            swipe(
                start = Offset(right * 0.72f, bottom * 0.12f),
                end = Offset(right * 0.72f, bottom * 0.88f),
                durationMillis = 200,
            )
        }
        rule.mainClock.advanceTimeBy(400)
        assertTrue("Quick drag on vinyl without 1s hold must not scrub, got $scrubbed", scrubbed.isEmpty())

        // 2. Quick horizontal left swipe starting directly on the exposed vinyl skips/replays instead.
        val record = rule.onNodeWithContentDescription("Cover of ${song.album}")
        record.performTouchInput {
            swipe(
                start = Offset(width * 0.88f, centerY),
                end = Offset(width * 0.20f, centerY),
                durationMillis = 200,
            )
        }
        rule.mainClock.advanceTimeBy(400)
        assertEquals(listOf("previous"), actions)
        assertTrue("Quick horizontal swipe on vinyl must not scrub, got $scrubbed", scrubbed.isEmpty())
    }

    @Test fun bottomDockShowsOnlyQueueOutputAndEq() {
        val clicks = mutableListOf<String>()
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = 10_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.BLUETOOTH, "Headphones"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 10f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(
                            onQueue = { clicks += "queue" },
                            onPlayOn = { clicks += "output" },
                            onEqualizer = { clicks += "eq" },
                            onSteer = { clicks += "steer" },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithText("Steer").assertDoesNotExist()
        rule.onNodeWithText("Sound").assertDoesNotExist()
        rule.onNodeWithText("Queue · 1").assertIsDisplayed().performClick()
        rule.onNodeWithText("Headphones").assertIsDisplayed().performClick()
        rule.onNodeWithText("EQ").assertIsDisplayed().performClick()
        assertEquals(listOf("queue", "output", "eq"), clicks)
    }

    @Test fun vinylScrubSlidesLeftOntoCoverToCancelWithoutCommitting() {
        val scrubbed = mutableListOf<Float>()
        var committed: Float? = null
        var cancelled = false
        var hintUsed = false
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = false,
            positionMs = 30_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = MiniPlayerAudioInfo(format = "FLAC", bitrateKbps = 920, sampleRateHz = 44_100, isLossless = true),
                        output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 30f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        showVinylSeekHint = true,
                        onVinylScrubUsed = { hintUsed = true },
                        cb = NowPlayingCallbacks(
                            onScrub = { scrubbed += it },
                            onScrubFinished = { committed = it },
                            onScrubCancel = { cancelled = true },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        val scrubZone = rule.onNodeWithContentDescription("Playback position")
        scrubZone.performTouchInput {
            down(Offset(right * 0.72f, bottom * 0.25f))
            advanceEventTime(1_050L)
            moveTo(Offset(right * 0.72f, bottom * 0.65f), delayMillis = 120L)
            // Drag far left back onto the album sleeve (past -36 dp cancel threshold).
            moveTo(Offset(-200f, bottom * 0.65f), delayMillis = 120L)
        }
        rule.mainClock.advanceTimeBy(120)
        rule.onNodeWithTag("vinyl-seek-hud").assertExists()
        rule.onNodeWithText("Release to cancel").assertExists()
        scrubZone.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(300)
        assertTrue("Expected scrub progress before dragging left to cancel", scrubbed.isNotEmpty())
        assertTrue("Expected onScrubCancel to fire on release over sleeve", cancelled)
        assertEquals("Cancelled scrub must not commit a seek", null, committed)
        assertTrue("Cancelled scrub must not dismiss the first-time hint", !hintUsed)
    }

    @Test fun coverSwipeShowsDirectionalNextReplayAndPreviousBadges() {
        val positionState = mutableStateOf(12_000L)
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = positionState.value, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state.copy(positionMs = positionState.value),
                        song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = positionState.value / 180_000f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        val cover = rule.onNodeWithContentDescription("Cover of ${song.album}")

        // Drag RIGHT past threshold -> "Next"
        cover.performTouchInput {
            down(Offset(width * 0.20f, centerY))
            moveTo(Offset(width * 0.58f, centerY), delayMillis = 80L)
        }
        rule.mainClock.advanceTimeBy(60)
        rule.onNodeWithTag("swipe-peek-badge").assertExists()
        rule.onNodeWithText("Next").assertExists()
        cover.performTouchInput { cancel() }
        rule.mainClock.advanceTimeBy(300)

        // Drag LEFT past threshold while >5s in -> "Replay"
        cover.performTouchInput {
            down(Offset(width * 0.60f, centerY))
            moveTo(Offset(width * 0.18f, centerY), delayMillis = 80L)
        }
        rule.mainClock.advanceTimeBy(60)
        rule.onNodeWithTag("swipe-peek-badge").assertExists()
        rule.onNodeWithText("Replay").assertExists()
        cover.performTouchInput { cancel() }
        rule.mainClock.advanceTimeBy(300)

        // Switch to <=5s in and drag LEFT -> "Previous"
        rule.runOnIdle { positionState.value = 2_000L }
        rule.mainClock.advanceTimeBy(300)
        cover.performTouchInput {
            down(Offset(width * 0.60f, centerY))
            moveTo(Offset(width * 0.18f, centerY), delayMillis = 80L)
        }
        rule.mainClock.advanceTimeBy(60)
        rule.onNodeWithTag("swipe-peek-badge").assertExists()
        rule.onNodeWithText("Previous").assertExists()
        cover.performTouchInput { cancel() }
    }

    @Test fun firstTimeVinylHintShowsAndDismissesAfterSuccessfulScrub() {
        val showHint = mutableStateOf(true)
        var committed: Float? = null
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = false,
            positionMs = 30_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 30f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        showVinylSeekHint = showHint.value,
                        onVinylScrubUsed = { showHint.value = false },
                        cb = NowPlayingCallbacks(
                            onScrub = {},
                            onScrubFinished = { committed = it },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithTag("vinyl-seek-hint").assertExists()
        rule.onNodeWithText("Hold vinyl 1s to seek").assertExists()

        // Complete a 1s vinyl scrub -> callback fires and hint disappears.
        val scrubZone = rule.onNodeWithContentDescription("Playback position")
        scrubZone.performTouchInput {
            down(Offset(right * 0.72f, bottom * 0.25f))
            advanceEventTime(1_050L)
            moveTo(Offset(right * 0.72f, bottom * 0.75f), delayMillis = 120L)
            up()
        }
        rule.mainClock.advanceTimeBy(600)
        assertTrue("Expected committed scrub fraction", committed != null)
        assertTrue("Expected hint to be dismissed after successful scrub", !showHint.value)
        rule.onNodeWithTag("vinyl-seek-hint").assertDoesNotExist()
    }

    @Test fun aThirdTapSeeksOnInsteadOfPausing() {
        val commits = mutableListOf<Float>()
        var toggled = 0
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = 60_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 60f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(
                            onPlayPause = { toggled++ },
                            onScrubFinished = { commits += it },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        val cover = rule.onNodeWithContentDescription("Cover of ${song.album}")

        cover.performTouchInput {
            doubleClick(Offset(width * 0.62f, centerY))
            advanceEventTime(200)
            click(Offset(width * 0.62f, centerY))
        }
        rule.mainClock.advanceTimeBy(500)
        rule.onNode(hasText("+20s")).assertExists()
        assertEquals(80_000f / 180_000f, commits.last(), 0.01f)
        assertEquals("The third tap must not pause", 0, toggled)

        // Once the badge is gone, a tap plays or pauses again.
        rule.mainClock.advanceTimeBy(1_000)
        cover.performTouchInput { click(Offset(width * 0.62f, centerY)) }
        rule.mainClock.advanceTimeBy(500)
        assertEquals(1, toggled)
    }

    @Test fun theMiddleOfTheRecordPausesAtOnceAndADragThereDoesNot() {
        val commits = mutableListOf<Float>()
        var toggled = 0
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = 60_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 60f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(
                            onPlayPause = { toggled++ },
                            onScrubFinished = { commits += it },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        val cover = rule.onNodeWithContentDescription("Cover of ${song.album}")

        cover.performTouchInput { click(Offset(width * 0.45f, centerY)) }
        rule.mainClock.advanceTimeBy(32)
        assertEquals("The middle must not wait for a second tap", 1, toggled)
        rule.mainClock.advanceTimeBy(600)
        assertEquals(1, toggled)

        cover.performTouchInput {
            down(Offset(width * 0.45f, centerY))
            moveTo(Offset(width * 0.52f, centerY), delayMillis = 80L)
            up()
        }
        rule.mainClock.advanceTimeBy(600)
        assertEquals("A drag that starts in the middle is not a tap", 1, toggled)

        // The next tap on a side is still a tap, and a double tap there still seeks.
        cover.performTouchInput { click(Offset(width * 0.62f, centerY)) }
        rule.mainClock.advanceTimeBy(600)
        assertEquals(2, toggled)
        cover.performTouchInput { doubleClick(Offset(width * 0.62f, centerY)) }
        rule.mainClock.advanceTimeBy(600)
        assertEquals(2, toggled)
        assertEquals(1, commits.size)
    }

    @Test fun aVinylHoldLetGoEarlyDoesNotPause() {
        val commits = mutableListOf<Float>()
        var toggled = 0
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = 60_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 60f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(
                            onPlayPause = { toggled++ },
                            onScrubFinished = { commits += it },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        val cover = rule.onNodeWithContentDescription("Cover of ${song.album}")

        val vinyl = rule.onNodeWithContentDescription("Playback position")
        vinyl.performTouchInput { down(Offset(right * 0.72f, centerY)); advanceEventTime(800); up() }
        rule.mainClock.advanceTimeBy(500)
        assertEquals("A hold let go early must not pause", 0, toggled)
        assertTrue(commits.isEmpty())

        vinyl.performTouchInput { down(Offset(right * 0.72f, centerY)); advanceEventTime(80); up() }
        rule.mainClock.advanceTimeBy(500)
        assertEquals("A quick tap on the vinyl still plays or pauses", 1, toggled)
        cover.assertExists()
    }

    @Test fun aJourneysPillOpensTuningAndDoesNotStartAMix() {
        val commits = mutableListOf<Float>()
        var toggled = 0
        var tuned = 0
        var started = 0
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = 60_000, durationMs = 180_000, shuffleMode = ShuffleMode.JOURNEY,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = 0.4f,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 60f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        steer = SteerCallbacks(energy = null, mood = null, onTune = { tuned++ }, onStartMix = { started++ }),
                        cb = NowPlayingCallbacks(
                            onPlayPause = { toggled++ },
                            onScrubFinished = { commits += it },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        val cover = rule.onNodeWithContentDescription("Cover of ${song.album}")

        rule.onNode(hasText("Tune")).performClick()
        rule.mainClock.advanceTimeBy(300)
        assertEquals(1, tuned)
        assertEquals("Tuning must not end the journey with a new mix", 0, started)
        assertEquals(0, toggled + commits.size)
        cover.assertExists()
    }

    @Test fun doubleTapLeftRewinds10sAndRightForwards10sOnCover() {
        val commits = mutableListOf<Float>()
        var toggled = 0
        val state = PlayerState(
            currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = true,
            positionMs = 60_000, durationMs = 180_000, shuffleMode = ShuffleMode.OFF,
            audioOutput = AudioOutput(AudioOutputType.SPEAKER, "Phone"),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.BALANCED, progress = 60f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(
                            onPlayPause = { toggled++ },
                            onScrubFinished = { commits += it },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        val cover = rule.onNodeWithContentDescription("Cover of ${song.album}")

        // Double-tap RIGHT -> +10s (60s -> 70s)
        cover.performTouchInput { doubleClick(Offset(width * 0.62f, centerY)) }
        rule.mainClock.advanceTimeBy(120)
        rule.onNodeWithTag("double-tap-seek-badge").assertExists()
        rule.onNode(hasText("+10s")).assertExists()
        assertEquals(70_000f / 180_000f, commits.last(), 0.01f)
        assertEquals("Double-tap seek must not toggle play/pause", 0, toggled)

        // Let badge clear, then double-tap LEFT -> -10s (60s -> 50s)
        rule.mainClock.advanceTimeBy(800)
        cover.performTouchInput { doubleClick(Offset(width * 0.22f, centerY)) }
        rule.mainClock.advanceTimeBy(120)
        rule.onNodeWithTag("double-tap-seek-badge").assertExists()
        rule.onNode(hasText("-10s")).assertExists()
        assertEquals(50_000f / 180_000f, commits.last(), 0.01f)
        assertEquals("Double-tap seek must not toggle play/pause", 0, toggled)
    }

    @Test fun playButtonReactsToLiveAudioEnergySmoothly() {
        val energy = mutableFloatStateOf(0f)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = false) {
                NeuPlayButton(
                    look = 1f,
                    onClick = {},
                    contentDescription = "Pause",
                    palette = neuPalette(),
                    levelProvider = { energy.floatValue },
                )
            }
        }
        repeat(4) {
            rule.mainClock.advanceTimeBy(32)
        }
        rule.runOnIdle { energy.floatValue = 0.85f }
        repeat(6) {
            rule.mainClock.advanceTimeBy(32)
        }
        rule.runOnIdle { energy.floatValue = 0.15f }
        repeat(4) {
            rule.mainClock.advanceTimeBy(32)
        }
        rule.onNodeWithContentDescription("Pause").assertExists()
    }

    @Test fun smartShuffleStatusPillShowsLiveSummaryAndOpensTuning() {
        var tuned = 0
        var started = 0
        val modeState = mutableStateOf(ShuffleMode.OFF)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val mode = modeState.value
            val state = PlayerState(
                currentSong = song, queue = listOf(song, designSong(2)), queueIndex = 0, isPlaying = false,
                positionMs = 10_000, durationMs = 180_000, shuffleMode = mode,
                audioOutput = AudioOutput(AudioOutputType.SPEAKER, null),
            )
            HarmonyTheme(darkTheme = true, dynamicColors = false, reducedMotion = true) {
                Column(Modifier.fillMaxSize()) {
                    NowPlayingBody(
                        state = state, song = song, landscape = false, palette = playerPalette(), isFavorite = false,
                        audioInfo = null, output = OutputChoice(null, false, null), journeyProgress = null,
                        smartStyle = SmartShuffleStyle.FLOW, progress = 10f / 180f, dragFraction = null,
                        waveform = FloatArray(10) { 0.5f }, playScale = 1f,
                        cb = NowPlayingCallbacks(),
                        steer = SteerCallbacks(
                            energy = if (mode == ShuffleMode.SMART) 0.25f else null,
                            mood = if (mode == ShuffleMode.SMART) com.harmony.core.model.MoodFilter.CALM else null,
                            onTune = { tuned++ },
                            onStartMix = { started++ },
                        ),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithText("Start a mix from this song").assertIsDisplayed().performClick()
        assertEquals(1, started)

        rule.runOnIdle { modeState.value = ShuffleMode.SMART }
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithText("Smart · Flow · Calm").assertIsDisplayed().performClick()
        rule.onNodeWithText("Tune").assertIsDisplayed()
        assertEquals(1, tuned)
    }
}
