package com.harmony.feature.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.harmony.core.model.MixSource
import com.harmony.core.model.MixState
import com.harmony.core.model.MoodFilter
import com.harmony.core.model.PlayerState
import com.harmony.core.model.ShuffleMode
import com.harmony.core.model.Song
import com.harmony.domain.shuffle.model.SmartShuffleStyle
import com.harmony.domain.playback.QueueMoves
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The queue sheet driven the way a finger drives it (long press on a row's
 * handle, then drag), against a player that moves entries as
 * PlaybackConnection does: checked by [QueueMoves], then Player.moveMediaItem
 * (the song playing keeps playing, its index follows it).
 *
 * Every entry has its own tag, so two copies of one song are told apart.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class QueueSheetInteractionTest {
    @get:Rule val rule = createComposeRule()

    private class Entry(val tag: Int, val song: Song)

    /** The player: a queue of entries; with [answerAtOnce] false the screen hears of a move only on [answer]. */
    private class FakePlayer(titles: List<String>) {
        val entries: MutableList<Entry>
        var current = 0
        var answerAtOnce = true
        var state by mutableStateOf(PlayerState())

        init {
            val ids = HashMap<String, Long>()
            entries = titles.mapIndexed { i, t ->
                val id = ids.getOrPut(t) { ids.size + 1L }
                Entry(i, Song(id, "file:///$id", t, "Artist", "Album", 1, null, null, null, null, null, null,
                    180_000, null, null, null, null, null, null, null, null))
            }.toMutableList()
            answer()
        }

        fun answer() {
            state = PlayerState(currentSong = entries[current].song, queue = entries.map { it.song }, queueIndex = current)
        }

        /** The song playing ends; the next one starts. */
        fun advance() { current++; answer() }

        /** An online mix's next song is ready: it joins right after the song playing. */
        fun insertNext(title: String) {
            val id = 900L + entries.size
            entries.add(current + 1, Entry(100 + entries.size, Song(id, "online:$id", title, "Artist", "Album", 1, null, null, null, null, null, null,
                180_000, null, null, null, null, null, null, null, null)))
            answer()
        }

        fun move(from: Int, to: Int, songId: Long, onDone: (Boolean) -> Unit) {
            val move = QueueMoves.resolve(entries.map { it.song.id.toString() }, current, from, to, songId.toString())
            if (move == null) { onDone(false); return }
            val playing = entries[current]
            entries.add(move.to, entries.removeAt(move.from))
            current = entries.indexOf(playing)
            if (answerAtOnce) answer()
            onDone(true)
        }

        fun playingTag() = entries[current].tag
        fun upcomingTags() = entries.drop(current + 1).map { it.tag }
    }

    private fun show(vararg titles: String): FakePlayer {
        val player = FakePlayer(titles.toList())
        rule.setContent {
            QueueSheetContent(player.state, onPlay = {}, onRemove = {}, onMove = player::move)
        }
        rule.waitForIdle()
        return player
    }

    /** The drag handles on screen, top to bottom: (title, top). */
    private fun handles(): List<Pair<String, Float>> =
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced }
            .mapNotNull { node ->
                val text = node.config[SemanticsProperties.ContentDescription].firstOrNull() ?: return@mapNotNull null
                if (text.startsWith("Reorder ")) text.removePrefix("Reorder ") to node.boundsInRoot.top else null
            }
            .sortedBy { it.second }

    private fun shown() = handles().map { it.first }

    private fun rowHeight(): Float = handles().let { it[it.size - 1].second - it[it.size - 2].second }

    private fun handle(title: String, occurrence: Int = 0) =
        rule.onAllNodesWithContentDescription("Reorder $title", useUnmergedTree = true).let { nodes ->
            val placed = nodes.fetchSemanticsNodes().indices
                .filter { nodes[it].fetchSemanticsNode().layoutInfo.isPlaced }
                .sortedBy { nodes[it].fetchSemanticsNode().boundsInRoot.top }
            nodes[placed[occurrence]]
        }

    /** Long-press the handle of the [occurrence]-th row titled [title] and drag it [rows] rows (down is positive). */
    private fun drag(title: String, rows: Int, occurrence: Int = 0) {
        val step = rowHeight()
        handle(title, occurrence).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(24) {
                moveBy(Offset(0f, rows * step / 24))
                advanceEventTime(16)
            }
            up()
        }
        rule.waitForIdle()
    }

    /** As [drag], with the song ending after the first [rowsBefore] rows of travel. */
    private fun dragAcrossASongChange(player: FakePlayer, title: String, rowsBefore: Int, rowsAfter: Int) {
        val step = rowHeight()
        val node = handle(title)
        node.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(12) { moveBy(Offset(0f, rowsBefore * step / 12)); advanceEventTime(16) }
        }
        rule.waitForIdle()
        player.advance()
        rule.waitForIdle()
        node.performTouchInput {
            repeat(12) { moveBy(Offset(0f, rowsAfter * step / 12)); advanceEventTime(16) }
            up()
        }
        rule.waitForIdle()
    }

    // ---- The cause: a row's gesture used the position it had when it first started listening.

    @Test fun aMovedRowCanBeMovedAgain() {
        val player = show("Now", "A", "B", "C", "D", "E")
        drag("A", 3)
        assertEquals(listOf(2, 3, 4, 1, 5), player.upcomingTags())
        drag("A", -2)
        assertEquals(listOf(2, 1, 3, 4, 5), player.upcomingTags())
        assertEquals(listOf("B", "A", "C", "D", "E"), shown())
    }

    @Test fun rowsShiftedByAMoveDragThemselves() {
        val player = show("Now", "A", "B", "C", "D", "E")
        drag("A", 2)
        assertEquals(listOf(2, 3, 1, 4, 5), player.upcomingTags())
        drag("B", 1)
        assertEquals(listOf(3, 2, 1, 4, 5), player.upcomingTags())
        drag("D", -3)
        assertEquals(listOf(4, 3, 2, 1, 5), player.upcomingTags())
        assertEquals(listOf("D", "C", "B", "A", "E"), shown())
    }

    @Test fun firstToLastAndBack() {
        val player = show("Now", "A", "B", "C", "D", "E")
        drag("A", 4)
        assertEquals(listOf(2, 3, 4, 5, 1), player.upcomingTags())
        drag("A", -4)
        assertEquals(listOf(1, 2, 3, 4, 5), player.upcomingTags())
        drag("E", -4)
        assertEquals(listOf(5, 1, 2, 3, 4), player.upcomingTags())
    }

    @Test fun adjacentSwapsBothWays() {
        val player = show("Now", "A", "B", "C", "D")
        drag("B", 1)
        assertEquals(listOf(1, 3, 2, 4), player.upcomingTags())
        drag("B", -1)
        assertEquals(listOf(1, 2, 3, 4), player.upcomingTags())
        drag("C", -1)
        assertEquals(listOf(1, 3, 2, 4), player.upcomingTags())
    }

    @Test fun onlyTheDraggedCopyOfADuplicateMoves() {
        // X is queued twice: tags 1 and 3.
        val player = show("Now", "X", "Y", "X", "Z")
        drag("X", -2, occurrence = 1)
        assertEquals(listOf(3, 1, 2, 4), player.upcomingTags())
        drag("X", 2, occurrence = 1)
        assertEquals(listOf(3, 2, 4, 1), player.upcomingTags())
        drag("Z", -2)
        assertEquals(listOf(4, 3, 2, 1), player.upcomingTags())
        assertEquals(listOf("Z", "X", "Y", "X"), shown())
    }

    @Test fun quickDragsBeforeThePlayerAnswers() {
        val player = show("Now", "A", "B", "C", "D", "E")
        player.answerAtOnce = false
        drag("A", 1)
        // The player has the move; the screen hasn't heard yet. Drag again.
        drag("A", 1)
        player.answer()
        rule.waitForIdle()
        assertEquals(listOf(2, 3, 1, 4, 5), player.upcomingTags())
        assertEquals(listOf("B", "C", "A", "D", "E"), shown())
    }

    @Test fun longQueue() {
        val player = show(*(listOf("Now") + (1..40).map { "S$it" }).toTypedArray())
        drag("S3", 2)
        drag("S1", 3)
        drag("S3", -4)
        val expected = (1..40).toMutableList().apply {
            add(4, removeAt(2))
            add(3, removeAt(0))
            add(0, removeAt(indexOf(3)))
        }
        assertEquals(expected, player.upcomingTags())
        assertEquals(41, player.entries.size)
    }

    @Test fun dragFromScrolledDownQueueAutoScrollsToTrueTop() {
        val player = show(*(listOf("Now") + (1..30).map { "S$it" }).toTypedArray())
        // Scroll far enough down that S1 is well off-screen above the viewport.
        rule.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("Reorder S22"))
        rule.waitForIdle()
        assertFalse("S1 should be scrolled out of view before dragging", "S1" in shown())

        val step = rowHeight()
        val firstVisibleBeforeDrag = shown().first()
        val node = handle("S20")
        // Drag S20 up to (and past) the top of the visible queue viewport.
        val travelUp = (shown().indexOf("S20") + 2).coerceAtLeast(3) * step
        node.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(12) {
                moveBy(Offset(0f, -travelUp / 12f))
                advanceEventTime(16)
            }
        }
        // Hold the finger at the top edge while the list auto-scrolls all the way to index 0.
        rule.mainClock.advanceTimeBy(3_500)
        rule.waitForIdle()
        node.performTouchInput { up() }
        rule.waitForIdle()

        val expected = (1..30).toMutableList().apply {
            add(0, removeAt(indexOf(20)))
        }
        assertEquals(expected, player.upcomingTags())
        assertTrue("Expected S20 before $firstVisibleBeforeDrag at the true top", shown().first() == "S20")
        assertEquals(31, player.entries.size)
    }

    @Test fun dragFromTopOfLongQueueAutoScrollsToBottom() {
        val player = show(*(listOf("Now") + (1..25).map { "S$it" }).toTypedArray())
        assertFalse("S25 should start off-screen below the viewport", "S25" in shown())

        val step = rowHeight()
        val node = handle("S2")
        // Drag S2 down to the bottom edge of the visible queue viewport.
        val travelDown = (shown().size + 1) * step
        node.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(12) {
                moveBy(Offset(0f, travelDown / 12f))
                advanceEventTime(16)
            }
        }
        rule.mainClock.advanceTimeBy(3_500)
        rule.waitForIdle()
        node.performTouchInput { up() }
        rule.waitForIdle()

        val expected = (1..25).toMutableList().apply {
            add(lastIndex, removeAt(indexOf(2)))
        }
        assertEquals(expected, player.upcomingTags())
        assertEquals(26, player.entries.size)
    }

    @Test fun draggingFirstVisibleRowDownDoesNotAutoScrollUp() {
        val player = show(*(listOf("Now") + (1..30).map { "S$it" }).toTypedArray())
        rule.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("Reorder S20"))
        rule.waitForIdle()
        val topVisible = shown().first()
        val topTag = topVisible.removePrefix("S").toInt()
        val startIndex = player.upcomingTags().indexOf(topTag)

        drag(topVisible, 2)

        val expected = (1..30).toMutableList().apply {
            add(startIndex + 2, removeAt(startIndex))
        }
        assertEquals(expected, player.upcomingTags())
    }

    @Test fun draggingWellAboveFirstVisibleWithLiveFingerJitterReachesTrueTop() {
        val player = show(*(listOf("Now") + (1..30).map { "S$it" }).toTypedArray())
        rule.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("Reorder S22"))
        rule.waitForIdle()
        assertFalse("S1 should be scrolled out of view before dragging", "S1" in shown())

        val step = rowHeight()
        val node = handle("S20")
        val travelUp = (shown().indexOf("S20") + 3) * step
        node.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(10) {
                moveBy(Offset(0f, -travelUp / 10f))
                advanceEventTime(16)
            }
        }
        // Simulate a real thumb generating continuous tiny move events while holding above the list.
        repeat(45) { tick ->
            val jitter = if (tick % 2 == 0) -1.5f else 1.5f
            node.performTouchInput {
                moveBy(Offset(0f, jitter))
                advanceEventTime(16)
            }
            rule.mainClock.advanceTimeBy(80)
        }
        rule.waitForIdle()
        node.performTouchInput { up() }
        rule.waitForIdle()

        val expected = (1..30).toMutableList().apply {
            add(0, removeAt(indexOf(20)))
        }
        assertEquals(expected, player.upcomingTags())
        assertEquals("S20", shown().first())
    }

    @Test fun draggingAboveFirstVisibleAcrossSectionHeadersReachesTrueTop() {
        val titles = listOf("Now") + (1..30).map { "S$it" }
        val player = FakePlayer(titles)
        player.state = player.state.copy(playNextCount = 3)
        rule.setContent {
            QueueSheetContent(player.state, onPlay = {}, onRemove = {}, onMove = { from, to, songId, onDone ->
                player.move(from, to, songId, onDone)
                player.state = player.state.copy(playNextCount = 4)
            })
        }
        rule.waitForIdle()
        rule.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("Reorder S24"))
        rule.waitForIdle()
        assertFalse("S1 should be off-screen", "S1" in shown())

        val step = rowHeight()
        val node = handle("S22")
        val travelUp = (shown().indexOf("S22") + 3) * step
        node.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(12) {
                moveBy(Offset(0f, -travelUp / 12f))
                advanceEventTime(16)
            }
        }
        rule.mainClock.advanceTimeBy(4_500)
        rule.waitForIdle()
        node.performTouchInput { up() }
        rule.waitForIdle()

        val expected = (1..30).toMutableList().apply {
            add(0, removeAt(indexOf(22)))
        }
        assertEquals(expected, player.upcomingTags())
        assertEquals("S22", shown().first())
    }

    @Test fun longPressHandleWithoutMovingDoesNotPlaySong() {
        val player = FakePlayer(listOf("Now", "A", "B", "C"))
        var played = -1
        rule.setContent {
            QueueSheetContent(player.state, onPlay = { played = it }, onRemove = {}, onMove = player::move)
        }
        rule.waitForIdle()

        handle("B").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            up()
        }
        rule.waitForIdle()

        assertEquals(-1, played)
        assertEquals(listOf(1, 2, 3), player.upcomingTags())
    }

    // ---- The song changing around a move.

    @Test fun dragAfterTheSongChanged() {
        val player = show("Now", "A", "B", "C", "D")
        player.advance()
        rule.waitForIdle()
        assertEquals(listOf("B", "C", "D"), shown())
        drag("D", -2)
        assertEquals(1, player.playingTag())
        assertEquals(listOf(4, 2, 3), player.upcomingTags())
        assertEquals(listOf("D", "B", "C"), shown())
    }

    @Test fun theSongEndsWhileDraggingToTheTop() {
        val player = show("Now", "A", "B", "C", "D")
        dragAcrossASongChange(player, "D", rowsBefore = -1, rowsAfter = -2)
        // A plays now, and D comes right after it: not behind it, where Next never goes.
        assertEquals(1, player.playingTag())
        assertEquals(listOf(4, 2, 3), player.upcomingTags())
        assertEquals(5, player.entries.size)
        assertEquals(listOf("D", "B", "C"), shown())
    }

    @Test fun theDraggedSongStartsPlaying() {
        val player = show("Now", "A", "B", "C", "D")
        dragAcrossASongChange(player, "A", rowsBefore = 1, rowsAfter = 1)
        // A started under the finger: it plays where it is, nothing else moves.
        assertEquals(1, player.playingTag())
        assertEquals(listOf(0, 1, 2, 3, 4), player.entries.map { it.tag })
        assertEquals(listOf("B", "C", "D"), shown())
    }

    // ---- The queue changes under the finger: an online song joins mid-drag.

    @Test fun anOnlineSongJoinsWhileDragging() {
        val player = show("Now", "A", "B", "C", "D")
        val step = rowHeight()
        val node = handle("D")
        node.performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(12) { moveBy(Offset(0f, -2 * step / 12)); advanceEventTime(16) }
        }
        rule.waitForIdle()
        // The mix's next song becomes ready while D is held between A and B.
        player.insertNext("Online")
        rule.waitForIdle()
        node.performTouchInput { up() }
        rule.waitForIdle()
        // D lands where it was dropped, right after A; the online song stays
        // where the player put it; nothing is lost or duplicated.
        assertEquals(listOf("Online", "A", "D", "B", "C"), player.entries.drop(1).map { it.song.title })
        assertEquals(listOf("Online", "A", "D", "B", "C"), shown())
    }

    @Test fun retargetKeepsTheNeighbourTheUserChose() {
        // Shown at the drop: A, D, B, C (D dropped at 1, after A). The player now has X first.
        assertEquals(4 to 2, QueueDrop.retarget(listOf(9L, 1L, 2L, 3L, 4L), 4L, listOf(1L, 4L, 2L, 3L), 1))
        // Dropped at the top: goes to the top, before whatever joined.
        assertEquals(4 to 0, QueueDrop.retarget(listOf(9L, 1L, 2L, 3L, 4L), 4L, listOf(4L, 1L, 2L, 3L), 0))
        // The dragged song left the queue meanwhile: no move.
        assertEquals(null, QueueDrop.retarget(listOf(9L, 1L, 2L), 4L, listOf(1L, 4L, 2L), 1))
    }

    // ---- The same moves without dragging (TalkBack's actions).

    @Test fun accessibilityMoves() {
        val player = show("Now", "A", "B", "C", "D")
        fun act(title: String, label: String) {
            val node = rule.onAllNodesWithContentDescription("$title by Artist")[0].fetchSemanticsNode()
            val action = node.config[SemanticsActions.CustomActions].first { it.label == label }
            rule.runOnIdle { action.action() }
            rule.waitForIdle()
        }
        act("A", "Move down")
        assertEquals(listOf(2, 1, 3, 4), player.upcomingTags())
        act("A", "Move down")
        assertEquals(listOf(2, 3, 1, 4), player.upcomingTags())
        act("D", "Move up")
        assertEquals(listOf(2, 3, 4, 1), player.upcomingTags())
        drag("B", 3)
        assertEquals(listOf(3, 4, 1, 2), player.upcomingTags())
    }

    @Test
    fun theMixBarStartsAndStopsAMix() {
        val player = FakePlayer(listOf("A", "B", "C"))
        var mix by mutableStateOf<MixState?>(null)
        var starts = 0
        var stops = 0
        rule.setContent {
            QueueSheetContent(
                player.state, onPlay = {}, onRemove = {}, onMove = player::move,
                mix = mix, mixAvailable = true,
                onStartMix = { starts++; mix = MixState(player.state.currentSong!!.id, "A", "Artist", 0L) },
                onStopMix = { stops++; mix = null },
            )
        }
        rule.onNodeWithText("Mix from this song").assertIsDisplayed()
        rule.onNodeWithText("From your library").assertIsDisplayed()
        rule.onNodeWithText("Start mix").performClick()
        rule.waitForIdle()
        assertEquals(1, starts)
        rule.onNodeWithText("Mix from A").assertIsDisplayed()
        rule.onNodeWithText("Stop mix").performClick()
        rule.waitForIdle()
        assertEquals(1, stops)
        rule.onNodeWithText("Mix from this song").assertIsDisplayed()
    }

    @Test
    fun theMixCardShowsItsSourceAndChangesItInOneTap() {
        val player = FakePlayer(listOf("A", "B", "C"))
        var choice by mutableStateOf<MixSource?>(MixSource.ONLINE)
        val chosen = mutableListOf<MixSource>()
        rule.setContent {
            QueueSheetContent(
                player.state, onPlay = {}, onRemove = {}, onMove = player::move,
                mixAvailable = true, mixChoice = choice,
                onChooseMixSource = { chosen += it; choice = it },
            )
        }
        rule.onNodeWithText("Online").assertIsDisplayed()
        rule.onNodeWithText("Online").performClick()
        rule.waitForIdle()
        // All three, at once.
        rule.onNodeWithText("Library").assertIsDisplayed()
        rule.onNodeWithText("Combined").assertIsDisplayed()
        rule.onNodeWithText("Combined").performClick()
        rule.waitForIdle()
        assertEquals(listOf(MixSource.COMBINED), chosen)
        rule.onNodeWithText("Combined").assertIsDisplayed()
    }

    @Test
    fun noMixBarWithoutTheEngine() {
        val player = FakePlayer(listOf("A", "B"))
        rule.setContent { QueueSheetContent(player.state, onPlay = {}, onRemove = {}, onMove = player::move) }
        assertEquals(0, rule.onAllNodesWithText("Mix from this song").fetchSemanticsNodes().size)
    }

    @Test
    fun smartBarAppearsInQueueAndSteersLive() {
        val player = FakePlayer(listOf("A", "B", "C"))
        var mode by mutableStateOf(ShuffleMode.OFF)
        var energy by mutableStateOf<Float?>(null)
        var mood by mutableStateOf<MoodFilter?>(null)
        var refreshed = 0
        var openedTune = 0

        rule.setContent {
            QueueSheetContent(
                player.state.copy(shuffleMode = mode),
                onPlay = {},
                onRemove = {},
                onMove = player::move,
                smartControls = QueueSmartControls(
                    shuffleMode = mode,
                    style = SmartShuffleStyle.FLOW,
                    energy = energy,
                    mood = mood,
                    journeyProgress = null,
                    activeJourneyMood = null,
                    onSelectMode = { mode = it },
                    onEnergy = { energy = it },
                    onMood = { mood = it },
                    onRegenerate = { refreshed++ },
                    onOpenTune = { openedTune++ },
                ),
            )
        }

        // Off state offers one-tap activation and Tune.
        rule.onNodeWithText("Smart Shuffle").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(ShuffleMode.SMART, mode)

        // Smart state shows live quick-steering chips.
        rule.onNodeWithText("Smart · Flow").assertIsDisplayed()
        rule.onNodeWithText("Calmer").performClick()
        rule.waitForIdle()
        assertEquals(0.3f, energy!!, 0.001f)

        rule.onNodeWithText("Livelier").performClick()
        rule.waitForIdle()
        assertEquals(0.5f, energy!!, 0.001f)

        rule.onNodeWithText("Mood").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Calm").performClick()
        rule.waitForIdle()
        assertEquals(MoodFilter.CALM, mood)
        rule.onNodeWithText("Calm").assertIsDisplayed()

        rule.onNodeWithText("Refresh").performScrollTo().performClick()
        assertEquals(1, refreshed)

        rule.onNodeWithText("Tune").performScrollTo().performClick()
        assertEquals(1, openedTune)
    }
}
