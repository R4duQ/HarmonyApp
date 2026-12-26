package com.harmony.feature.player

import com.harmony.core.model.MoodFilter
import com.harmony.core.model.ShuffleMode
import com.harmony.domain.shuffle.model.SmartShuffleStyle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Surface
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.material.icons.rounded.LibraryAddCheck
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harmony.core.model.MixSource
import com.harmony.core.model.MixState
import com.harmony.domain.online.CandidateStage
import com.harmony.domain.online.MatchVerdict
import com.harmony.domain.online.OnlineCandidate
import com.harmony.domain.online.OnlineMixState
import com.harmony.domain.online.OnlineProgress
import com.harmony.domain.online.StopReason
import com.harmony.domain.online.progress
import com.harmony.domain.online.SeedBasis
import com.harmony.domain.online.SeedStatus
import com.harmony.core.model.PlayerState
import com.harmony.core.model.Song
import com.harmony.domain.playback.KeepStatus
import com.harmony.domain.playback.OnlineSongs
import com.harmony.core.ui.component.Artwork
import com.harmony.core.ui.component.formatDuration

/**
 * The queue, as its own surface rather than a plain list bolted under the
 * player.
 *
 * Design notes, and why it is deliberately not the same as Harmony's other
 * lists: everywhere else a row is a thing you tap to play. Here a row is
 * something you *move*, and tapping to play is the secondary action. So the
 * drag handle gets a real 48dp target on the leading edge, the rows are
 * flatter and denser than EditorialCard rows (you are scanning order, not
 * browsing covers), and the currently playing track is lifted out into its
 * own header card instead of being one highlighted row among two hundred.
 *
 * It also takes the player's own palette rather than the Material scheme.
 * Previously it read `MaterialTheme.colorScheme` directly, so with dynamic
 * colour on it rendered green over the player's purple.
 *
 * ## Queue semantics
 *
 * Already-played tracks are hidden from this list but are NOT removed from the
 * player's queue — "previous" has to keep working. So this is a DISPLAY filter
 * only: the list renders from the current track onward, while every index
 * handed back to the player is translated to its absolute queue position, so
 * the two views can never disagree.
 *
 * Section headers render INSIDE the row item at each boundary rather than as
 * separate LazyColumn items, so a row's list index plus the index of the
 * first upcoming song is its queue index.
 *
 * Each row is one queue ENTRY: the same song queued twice is two rows, and
 * moving or removing one never touches the other.
 *
 * ## Drag
 *
 *  - Long-press gated, and only on the handle. That is what stops the gesture
 *    from fighting the bottom sheet's own drag and the list's scroll; the
 *    three consumers never contend for the same pointer.
 *  - Row height is MEASURED, not looked up. The previous version resolved it
 *    from `visibleItemsInfo.firstOrNull { it.index == index }` using the
 *    absolute queue index against LazyColumn's relative indices — those only
 *    coincide while the queue sits at track 0, so every other time it silently
 *    fell back to a hard-coded 64f and the reorder threshold was wrong.
 *    Measuring also means the header on a boundary row cannot skew it.
 *  - Half a row of travel moves the row one slot, locally; the player gets
 *    one move, on drop, with the song it is moving. It refuses a move whose
 *    song is no longer there and keeps moves after the song playing, so a
 *    queue that changed under the finger (the song ended, Smart Shuffle
 *    appended) can't move the wrong song or hide one in the history.
 *  - The gesture finds its row by key at each start, never by a position
 *    remembered from an earlier drag.
 */
@Composable
fun QueueSheet(
    viewModel: PlayerViewModel,
    onOpenSmartShuffle: () -> Unit = {},
) {
    val state by viewModel.queueSheetState.collectAsStateWithLifecycle()
    val mix by viewModel.mix.collectAsStateWithLifecycle()
    val online by viewModel.onlineMix.collectAsStateWithLifecycle()
    val keepStatus by viewModel.keepStatus.collectAsStateWithLifecycle()
    val mixChoice by viewModel.mixSourceChoice.collectAsStateWithLifecycle()
    val smartStyle by viewModel.smartShuffleStyle.collectAsStateWithLifecycle()
    val energy by viewModel.energySliderValue.collectAsStateWithLifecycle()
    val mood by viewModel.moodFilter.collectAsStateWithLifecycle()
    val journeyProgress by viewModel.journeyProgress.collectAsStateWithLifecycle()
    val activeJourneyMood by viewModel.activeJourneyMood.collectAsStateWithLifecycle()
    val smartControls = QueueSmartControls(
        shuffleMode = state.shuffleMode,
        style = smartStyle,
        energy = energy,
        mood = mood,
        journeyProgress = journeyProgress,
        activeJourneyMood = activeJourneyMood,
        onSelectMode = viewModel::setShuffleMode,
        onEnergy = viewModel::onEnergySliderChange,
        onMood = viewModel::onMoodFilterSelected,
        onRegenerate = viewModel::onRegenerateSmartQueue,
        onOpenTune = onOpenSmartShuffle,
    )
    QueueSheetContent(
        mixChoice = mixChoice,
        onChooseMixSource = viewModel::onChooseMixSource,
        keepStatus = keepStatus,
        onKeep = viewModel::onKeep,
        onKeepAll = viewModel::onKeepAll,
        online = online,
        state = state,
        onPlay = viewModel::onQueueItemClick,
        onRemove = viewModel::onRemoveQueueItem,
        onMove = { from, to, songId, onDone -> viewModel.onMoveQueueItem(from, to, songId, onDone) },
        mix = mix,
        mixAvailable = viewModel.mixAvailable,
        onStartMix = viewModel::onStartMix,
        onStopMix = viewModel::onStopMix,
        onRetryOnline = viewModel::onRetryOnlineMix,
        onDropCandidate = viewModel::onDropOnlineCandidate,
        smartControls = smartControls,
    )
}

/** Live Smart Shuffle quick-steering controls displayed directly in the queue sheet. */
internal data class QueueSmartControls(
    val shuffleMode: ShuffleMode,
    val style: SmartShuffleStyle,
    val energy: Float?,
    val mood: MoodFilter?,
    val journeyProgress: Float?,
    val activeJourneyMood: MoodFilter?,
    val onSelectMode: (ShuffleMode) -> Unit,
    val onEnergy: (Float) -> Unit,
    val onMood: (MoodFilter?) -> Unit,
    val onRegenerate: () -> Unit,
    val onOpenTune: () -> Unit,
)

/**
 * The queue sheet for [state]. [onMove] moves the queue entry at `from`
 * (holding song `songId`) to `to` and reports whether the player made the
 * move; `from` and `to` are queue indices.
 */
@Composable
internal fun QueueSheetContent(
    state: PlayerState,
    onPlay: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onMove: (from: Int, to: Int, songId: Long, onDone: (Boolean) -> Unit) -> Unit,
    mix: MixState? = null,
    mixAvailable: Boolean = false,
    onStartMix: () -> Unit = {},
    onStopMix: () -> Unit = {},
    online: OnlineMixState = OnlineMixState(),
    keepStatus: Map<String, KeepStatus> = emptyMap(),
    onKeep: (Song) -> Unit = {},
    onKeepAll: () -> Unit = {},
    /** The source "Start mix" uses; null while online mixes are off (library only). */
    mixChoice: MixSource? = null,
    onChooseMixSource: (MixSource) -> Unit = {},
    onRetryOnline: () -> Unit = {},
    onDropCandidate: (String) -> Unit = {},
    smartControls: QueueSmartControls? = null,
) {
    val listState = rememberLazyListState()
    val palette = playerPalette()

    val currentIndex = state.queueIndex.coerceAtLeast(0)
    val firstUpcoming = currentIndex + 1
    val priorityEnd = currentIndex + state.playNextCount
    val nowPlaying = state.queue.getOrNull(currentIndex)
    // Already-played tracks stay in the player's queue so "previous" keeps
    // working; they are only filtered out of this view.
    val queueUpcoming = if (state.queue.isEmpty()) emptyList() else state.queue.drop(firstUpcoming)

    // Every row is keyed by its queue entry, not by its position or its song:
    // the same song can be queued twice, and each copy is its own row (see
    // QueueKeys). The key is also what the drag gesture is bound to.
    val keys = remember { QueueKeys() }
    val queueEntries = remember(queueUpcoming) { keys.entriesFor(queueUpcoming) }

    // Drag state.
    //
    // `localOrder` is a LOCAL copy of the upcoming rows that the drag
    // mutates. While it is non-null the list renders from it and nothing is
    // sent to the player: the whole move commits once, on drop. It then
    // stays until the player's queue comes back with the move (or the move is
    // refused), so the list doesn't snap back to the old order for a frame.
    var localOrder by remember { mutableStateOf<List<QueueEntry>?>(null) }
    var draggedKey by remember { mutableStateOf<Long?>(null) }
    var dragFrom by remember { mutableIntStateOf(-1) }
    var dragTo by remember { mutableIntStateOf(-1) }
    var dragBase by remember { mutableIntStateOf(0) }
    // The player's own order when the drag began, to tell at the drop whether
    // the queue itself changed meanwhile (a move still awaiting the player's
    // answer is not a change: the screen already shows it).
    var dragPlayerKeys by remember { mutableStateOf<List<Long>>(emptyList()) }
    // Pointer Y in LazyColumn viewport coordinates and the offset within the
    // grabbed row. Driving both visuals and swaps directly from the container's
    // pointer coordinates prevents drift across section headers, graphicsLayer
    // clamping, or item swaps, and keeps the gesture alive even when scrolling
    // past viewport edges.
    var fingerY by remember { mutableFloatStateOf(0f) }
    var grabOffsetInRow by remember { mutableFloatStateOf(0f) }
    // All rows are the same height, so one measurement serves every drag.
    var rowHeightPx by remember { mutableFloatStateOf(0f) }
    // Edge auto-scroll arms only after the user drags toward that edge, so
    // long-pressing the first or last visible row doesn't scroll on its own.
    var autoScrollUpArmed by remember { mutableStateOf(false) }
    var autoScrollDownArmed by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val fallbackRowHeightPx = with(density) { 72.dp.toPx() }
    fun currentRowHeightPx(): Float = rowHeightPx.takeIf { it > 0f } ?: fallbackRowHeightPx

    val upcoming = localOrder ?: queueEntries

    // A row's gesture keeps running for as long as the row exists, through
    // every move and every change of song. Positions read when it started are
    // stale by the next drag: that was the bug where the second move of a row
    // (or a row shifted by an earlier move) moved another song, jumped the
    // list back to an old order, or dropped a song behind the one playing.
    // So the gesture finds its row in the list as it is NOW, at each start.
    val latestUpcoming by rememberUpdatedState(upcoming)
    val latestFirstUpcoming by rememberUpdatedState(firstUpcoming)
    val latestOnMove by rememberUpdatedState(onMove)
    // The player's own order, as it is now: a song can join it mid-drag (an
    // online mix's next song becomes ready), shifting every index after it.
    val latestEntries by rememberUpdatedState(queueEntries)

    // The player's answer (a new queue, or another song playing) replaces the local order.
    LaunchedEffect(state.queue, state.queueIndex) {
        if (draggedKey == null) localOrder = null
    }

    // A lazy list keeps its scroll position on the KEY of its first visible
    // row. Reordering past that row then scrolls the list on its own: the row
    // being dragged slid out of view, which ended the drag with nothing moved.
    // Each reorder pins the viewport to where it is instead.
    fun holdViewport() {
        listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
    }

    // Swaps the dragged row locally across every visible neighbor whose midpoint
    // the dragged row has crossed, using the pointer's direct Y position inside
    // the LazyColumn viewport. Keeping swaps within visible items ensures the
    // dragged row stays visible while the auto-scroll loop brings off-screen
    // rows into view one by one.
    fun updateSwapFromFingerPosition() {
        val current = localOrder ?: return
        val rowHeight = currentRowHeightPx()
        if (draggedKey == null || rowHeight <= 0f || dragTo !in current.indices) return

        val visible = listState.layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return

        val desiredRowTop = fingerY - grabOffsetInRow
        val desiredRowBottom = desiredRowTop + rowHeight

        val startIndex = dragTo
        var order: List<QueueEntry> = current
        var swapped = false

        while (dragTo < order.lastIndex) {
            val nextInfo = visible.firstOrNull { it.index == dragTo + 1 } ?: break
            val nextRowTop = nextInfo.offset + (nextInfo.size - rowHeight).coerceAtLeast(0f)
            val nextRowMid = nextRowTop + rowHeight / 2f
            if (desiredRowBottom > nextRowMid) {
                order = order.moved(dragTo, dragTo + 1)
                dragTo += 1
                swapped = true
            } else {
                break
            }
        }

        while (dragTo > 0) {
            val prevInfo = visible.firstOrNull { it.index == dragTo - 1 } ?: break
            val prevRowTop = prevInfo.offset + (prevInfo.size - rowHeight).coerceAtLeast(0f)
            val prevRowMid = prevRowTop + rowHeight / 2f
            if (desiredRowTop < prevRowMid) {
                order = order.moved(dragTo, dragTo - 1)
                dragTo -= 1
                swapped = true
            } else {
                break
            }
        }

        if (swapped) {
            val firstVisible = listState.firstVisibleItemIndex
            val touchedAnchor = firstVisible in minOf(startIndex, dragTo)..maxOf(startIndex, dragTo)
            if (touchedAnchor) holdViewport()
            localOrder = order
        }
    }

    // Auto-scroll the queue when holding a dragged row near or past the top or
    // bottom edge of the viewport so a track far down in a long queue can be
    // dragged all the way to the true top (or bottom) in one gesture.
    // Driven by snapshotFlow so no animation frames are scheduled while idle
    // or once the list reaches the top/bottom.
    LaunchedEffect(draggedKey) {
        val activeKey = draggedKey ?: return@LaunchedEffect
        val minSpeedPxPerSec = with(density) { 80.dp.toPx() }
        val edgeSpeedPxPerSec = with(density) { 320.dp.toPx() }
        val maxSpeedPxPerSec = with(density) { 640.dp.toPx() }
        val maxEdgeZonePx = with(density) { 56.dp.toPx() }
        val pastEdgeBoostPx = with(density) { 96.dp.toPx() }

        fun speedForOverlap(overlap: Float, edgeZone: Float): Float {
            return if (overlap <= edgeZone) {
                val t = (overlap / edgeZone).coerceIn(0f, 1f)
                minSpeedPxPerSec + (edgeSpeedPxPerSec - minSpeedPxPerSec) * t * t
            } else {
                val extra = ((overlap - edgeZone) / pastEdgeBoostPx).coerceIn(0f, 1f)
                edgeSpeedPxPerSec + (maxSpeedPxPerSec - edgeSpeedPxPerSec) * extra
            }
        }

        fun computeAutoScrollSpeed(): Float {
            val layoutInfo = listState.layoutInfo
            val viewportStart = layoutInfo.viewportStartOffset.toFloat()
            val viewportEnd = layoutInfo.viewportEndOffset.toFloat()
            val viewportHeight = viewportEnd - viewportStart
            if (viewportHeight <= 0f) return 0f

            val rowHeight = currentRowHeightPx()
            val desiredRowTop = fingerY - grabOffsetInRow
            val desiredRowBottom = desiredRowTop + rowHeight

            val edgeZone = minOf(maxEdgeZonePx, viewportHeight * 0.20f)
            if (edgeZone <= 0f) return 0f

            val topOverlap = (viewportStart + edgeZone) - desiredRowTop
            val bottomOverlap = desiredRowBottom - (viewportEnd - edgeZone)

            return when {
                autoScrollUpArmed && topOverlap > 0f && topOverlap > bottomOverlap && listState.canScrollBackward ->
                    -speedForOverlap(topOverlap, edgeZone)
                autoScrollDownArmed && bottomOverlap > 0f && bottomOverlap > topOverlap && listState.canScrollForward ->
                    speedForOverlap(bottomOverlap, edgeZone)
                else -> 0f
            }
        }

        snapshotFlow { computeAutoScrollSpeed() != 0f }
            .distinctUntilChanged()
            .collectLatest { active ->
                if (!active) return@collectLatest
                var lastFrameNanos = 0L
                var stalledFrames = 0
                val maxStalledFrames = 5
                while (draggedKey == activeKey) {
                    if (computeAutoScrollSpeed() == 0f) break
                    val frameTimeNanos = withFrameNanos { it }
                    val dtSec = if (lastFrameNanos == 0L) {
                        0f
                    } else {
                        ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    }
                    lastFrameNanos = frameTimeNanos
                    if (dtSec <= 0f) continue

                    val speed = computeAutoScrollSpeed()
                    if (speed == 0f) break

                    val consumed = listState.scrollBy(speed * dtSec)
                    // A layout pass triggered by holdViewport()/requestScrollToItem can make
                    // scrollBy return 0f for a single frame, so allow a brief retry before
                    // breaking out of a genuinely stuck viewport.
                    if (consumed == 0f) {
                        if (++stalledFrames >= maxStalledFrames) break
                        continue
                    }
                    stalledFrames = 0
                    updateSwapFromFingerPosition()
                }
            }
    }

    /**
     * Sends one move: the row at [from] of [before] to [to], [base] being the
     * queue index of the first row. The player checks the song is still
     * there and keeps the move among the upcoming songs.
     */
    fun commitMove(before: List<QueueEntry>, from: Int, to: Int, base: Int) {
        if (from == to || from !in before.indices || to !in before.indices) {
            localOrder = null
            return
        }
        val after = before.moved(from, to)
        keys.onMoved(after)
        holdViewport()
        // Two copies of one song swapped: nothing visible changes, and the
        // player's queue won't either, so there is no answer to wait for.
        localOrder = if (after.map { it.song.id } == before.map { it.song.id }) null else after
        latestOnMove(base + from, base + to, before[from].song.id) { moved ->
            if (!moved) localOrder = null
        }
    }

    // Proportional rather than a hard-coded 480dp: that number wasted space on
    // a tall phone and overflowed in landscape.
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.58f).dp

    Column(Modifier.fillMaxWidth()) {
        QueueHeader(upcoming.size, palette, state.shuffleMode, picks = state.playNextCount)

        if (nowPlaying != null) {
            NowPlayingCard(
                title = nowPlaying.title,
                artist = nowPlaying.artist,
                artworkUri = nowPlaying.artworkUri,
                palette = palette,
                trailing = if (OnlineSongs.isOnline(nowPlaying)) {
                    { KeepButton(nowPlaying, keepStatus.of(nowPlaying), palette, onKeep, withLabel = true) }
                } else null,
            )
        }

        // A computer's song (a negative id) has no vector here: no mix from it. A song an
        // online mix prepared has its YouTube Music id, so a mix can start from it.
        val canMix = mixAvailable && nowPlaying != null &&
            (nowPlaying.id >= 0 || com.harmony.domain.playback.OnlineSongs.isOnline(nowPlaying))
        if (mix != null || canMix) {
            MixBar(mix = mix, choice = mixChoice, palette = palette, onStart = onStartMix, onStop = onStopMix, onChoose = onChooseMixSource)
        }
        if (smartControls != null) {
            QueueSmartBar(controls = smartControls, mixActive = mix != null, palette = palette)
        }
        if (mix != null && mix.source != MixSource.OFFLINE) {
            // "Save all to library" while an online song of the queue is not in the library yet.
            val onlineInQueue = state.queue.filter(OnlineSongs::isOnline)
            val unkept = onlineInQueue.count { keepStatus.of(it) !is KeepStatus.Kept }
            val keepingCount = onlineInQueue.count { keepStatus.of(it) is KeepStatus.Keeping }
            val keptCount = onlineInQueue.count { keepStatus.of(it) is KeepStatus.Kept }
            OnlineMixPanel(
                online = online,
                source = mix.source,
                upcomingEmpty = queueUpcoming.isEmpty(),
                palette = palette,
                unkept = unkept,
                keepingCount = keepingCount,
                keptCount = keptCount,
                totalOnline = onlineInQueue.size,
                onKeepAll = onKeepAll,
                onRetry = onRetryOnline,
                onDropCandidate = onDropCandidate,
            )
        }

        if (upcoming.isEmpty()) {
            QueueEmptyState(palette)
            return@Column
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .pointerInput(layoutDirection) {
                    val handleWidthPx = 48.dp.toPx()
                    val armThreshold = 8.dp.toPx()
                    val disarmThreshold = 16.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val inHandleX = if (layoutDirection == LayoutDirection.Rtl) {
                            down.position.x >= size.width - handleWidthPx
                        } else {
                            down.position.x <= handleWidthPx
                        }
                        if (!inHandleX) return@awaitEachGesture

                        val rowHeight = currentRowHeightPx()
                        val hitInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                            val rowTop = info.offset + (info.size - rowHeight).coerceAtLeast(0f)
                            val rowBottom = info.offset + info.size.toFloat()
                            down.position.y in rowTop..rowBottom
                        } ?: return@awaitEachGesture
                        val hitKey = hitInfo.key as? Long ?: return@awaitEachGesture

                        val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture

                        val order = latestUpcoming
                        val startIndex = order.indexOfFirst { it.key == hitKey }
                        if (startIndex < 0) return@awaitEachGesture

                        val startRowHeight = currentRowHeightPx()
                        val currentInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == hitKey }
                        val startRowTop = if (currentInfo != null) {
                            currentInfo.offset + (currentInfo.size - startRowHeight).coerceAtLeast(0f)
                        } else {
                            longPress.position.y - startRowHeight / 2f
                        }

                        localOrder = order
                        draggedKey = hitKey
                        dragFrom = startIndex
                        dragTo = startIndex
                        dragBase = latestFirstUpcoming
                        dragPlayerKeys = latestEntries.map { it.key }
                        grabOffsetInRow = (longPress.position.y - startRowTop).coerceIn(0f, startRowHeight)
                        fingerY = longPress.position.y
                        autoScrollUpArmed = false
                        autoScrollDownArmed = false
                        var upwardTravel = 0f
                        var downwardTravel = 0f

                        var finishedNormally = false
                        try {
                            // Read subsequent moves and the final UP in Initial pass so this
                            // container gesture runs before LazyColumn's own scrollable and
                            // before QueueRow's clickable: neither can steal the drag or fire
                            // onClick on release.
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == longPress.id } ?: break
                                if (!change.pressed) {
                                    if (change.changedToUp()) {
                                        change.consume()
                                        finishedNormally = true
                                    }
                                    break
                                }
                                val deltaY = change.position.y - change.previousPosition.y
                                change.consume()
                                if (deltaY < 0f) {
                                    upwardTravel += -deltaY
                                    downwardTravel = 0f
                                    if (upwardTravel >= armThreshold) autoScrollUpArmed = true
                                    if (upwardTravel >= disarmThreshold) autoScrollDownArmed = false
                                } else if (deltaY > 0f) {
                                    downwardTravel += deltaY
                                    upwardTravel = 0f
                                    if (downwardTravel >= armThreshold) autoScrollDownArmed = true
                                    if (downwardTravel >= disarmThreshold) autoScrollUpArmed = false
                                }
                                fingerY = change.position.y
                                updateSwapFromFingerPosition()
                            }
                        } finally {
                            val finalOrder = localOrder
                            val from = dragFrom
                            val to = dragTo
                            draggedKey = null
                            dragFrom = -1
                            dragTo = -1
                            autoScrollUpArmed = false
                            autoScrollDownArmed = false

                            if (!finishedNormally || finalOrder == null) {
                                localOrder = null
                            } else {
                                val started = finalOrder.moved(to, from)
                                val now = latestEntries
                                if (now.map { it.key } == dragPlayerKeys && latestFirstUpcoming == dragBase) {
                                    commitMove(started, from, to, dragBase)
                                } else {
                                    // The queue changed under the finger. Keep what the
                                    // user meant, "this song right after that one", on the
                                    // queue as it is now; indices from the start would be
                                    // refused, and the row would jump back.
                                    val move = QueueDrop.retarget(now.map { it.key }, hitKey, finalOrder.map { it.key }, to)
                                    if (move == null) localOrder = null
                                    else commitMove(now, move.first, move.second, latestFirstUpcoming)
                                }
                            }
                        }
                    }
                },
        ) {
            itemsIndexed(items = upcoming, key = { _, entry -> entry.key }) { rel, entry ->
                val song = entry.song
                val absolute = firstUpcoming + rel
                val isDragging = entry.key == draggedKey
                val liftScale by animateFloatAsState(
                    targetValue = if (isDragging) 1.02f else 1f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
                    label = "queue-lift",
                )
                val liftShadow by animateFloatAsState(
                    targetValue = if (isDragging) 10f else 0f,
                    label = "queue-shadow",
                )

                Column(modifier = Modifier.zIndex(if (isDragging) 1f else 0f)) {
                    when {
                        state.playNextCount > 0 && absolute == firstUpcoming ->
                            QueueSectionLabel("You added", palette, accent = true)
                        state.playNextCount > 0 && absolute == priorityEnd + 1 ->
                            QueueSectionLabel(if (mix != null) "From the mix" else "Then", palette)
                        state.playNextCount == 0 && absolute == firstUpcoming ->
                            QueueSectionLabel(if (mix != null) "From the mix" else "Next", palette)
                    }

                    QueueRow(
                        title = song.title,
                        artist = song.artist,
                        artworkUri = song.artworkUri,
                        durationMs = song.durationMs,
                        palette = palette,
                        picked = state.playNextCount > 0 && absolute <= priorityEnd,
                        isOnline = OnlineSongs.isOnline(song),
                        isDragging = isDragging,
                        canMoveUp = rel > 0,
                        canMoveDown = rel < upcoming.lastIndex,
                        onClick = { if (draggedKey == null) onPlay(absolute) },
                        onRemove = { onRemove(absolute) },
                        onMoveUp = { commitMove(upcoming, rel, rel - 1, firstUpcoming) },
                        onMoveDown = { commitMove(upcoming, rel, rel + 1, firstUpcoming) },
                        onMeasured = { height -> if (height > 0) rowHeightPx = height.toFloat() },
                        trailing = if (OnlineSongs.isOnline(song)) {
                            { KeepButton(song, keepStatus.of(song), palette, onKeep) }
                        } else null,
                        modifier = Modifier
                            // Non-dragged rows slide out of the way; the dragged
                            // one is positioned by its own translation instead.
                            .then(if (isDragging) Modifier else Modifier.animateItem())
                            .graphicsLayer {
                                translationY = if (isDragging) {
                                    val layoutInfo = listState.layoutInfo
                                    val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == entry.key }
                                    val rowHeight = currentRowHeightPx()
                                    if (itemInfo != null && layoutInfo.viewportEndOffset > layoutInfo.viewportStartOffset) {
                                        val actualRowTop = itemInfo.offset + (itemInfo.size - rowHeight).coerceAtLeast(0f)
                                        val desiredRowTop = fingerY - grabOffsetInRow
                                        val viewportStart = layoutInfo.viewportStartOffset.toFloat()
                                        val maxTop = (layoutInfo.viewportEndOffset - rowHeight).coerceAtLeast(viewportStart)
                                        val clampedTop = desiredRowTop.coerceIn(viewportStart, maxTop)
                                        clampedTop - actualRowTop
                                    } else {
                                        0f
                                    }
                                } else {
                                    0f
                                }
                                scaleX = liftScale
                                scaleY = liftScale
                                shadowElevation = liftShadow
                            },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------

@Composable
private fun QueueHeader(upcomingCount: Int, palette: PlayerPalette, shuffleMode: ShuffleMode = ShuffleMode.OFF, picks: Int = 0) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 14.dp)) {
        Text("Up next", style = com.harmony.core.ui.theme.RoomType.nameL, color = palette.ink, modifier = Modifier.semantics { heading() })
        Text(
            when (upcomingCount) {
                0 -> "Nothing after this"
                1 -> "1 song up next"
                else -> "$upcomingCount songs up next"
            },
            style = com.harmony.core.ui.theme.RoomType.bodySmall,
            color = palette.muted,
        )
        // Shuffle reorders what comes after your picks, never the picks: say so,
        // so a reshuffled list doesn't read as your selection being lost.
        if (shuffleMode != ShuffleMode.OFF && picks > 0) {
            Text(
                "${shuffleName(shuffleMode)} is on · the ${if (picks == 1) "song you added plays" else "$picks songs you added play"} first",
                style = com.harmony.core.ui.theme.RoomType.bodySmall,
                color = palette.accent,
                modifier = Modifier.padding(top = 2.dp).testTag(QueueTags.SHUFFLE_NOTE),
            )
        }
    }
}

private fun shuffleName(mode: ShuffleMode) = when (mode) {
    ShuffleMode.OFF -> "Shuffle"
    ShuffleMode.RANDOM -> "Shuffle"
    else -> "Smart Shuffle"
}

internal object QueueTags {
    const val SHUFFLE_NOTE = "queue_shuffle_note"
    fun pick(title: String) = "queue_pick_$title"
}

/**
 * The current track, lifted out of the list.
 *
 * It is the one row you never reorder or remove, so giving it the same
 * affordances as the rest was misleading — it had a drag handle that could not
 * legally move anywhere and a disabled remove button.
 */
@Composable
private fun NowPlayingCard(
    title: String,
    artist: String,
    artworkUri: String?,
    palette: PlayerPalette,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(palette.control)
            .padding(12.dp)
            .semantics { contentDescription = "Now playing: $title by $artist" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(artworkUri, null, Modifier.size(52.dp), cornerRadius = 10.dp)
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    "NOW PLAYING",
                    style = com.harmony.core.ui.theme.RoomType.micro,
                    color = palette.accent,
                    modifier = Modifier.padding(start = 5.dp),
                )
            }
            Text(
                title,
                style = com.harmony.core.ui.theme.RoomType.title,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp, start = 1.dp),
            )
            Text(
                artist,
                style = com.harmony.core.ui.theme.RoomType.bodySmall,
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 1.dp),
            )
        }
        trailing?.invoke()
    }
}

/**
 * "Mix from this song": a radio from the song playing. The card says where
 * it will draw from before it starts (Library, Combined, Online) and changes
 * it in one tap, all three shown at once; [choice] is null while online mixes
 * are off, and then there is nothing to choose. Changing the source of a mix
 * that runs starts it again from the song playing. While it runs, the card
 * names the seed song the mix keeps returning to.
 */
@Composable
private fun MixBar(
    mix: MixState?,
    choice: MixSource?,
    palette: PlayerPalette,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onChoose: (MixSource) -> Unit,
) {
    val source = mix?.source ?: choice ?: MixSource.OFFLINE
    var choosing by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (mix != null) palette.accent.copy(alpha = 0.14f) else palette.control)
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Radio, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(start = 10.dp),
        ) {
            Text(
                if (mix != null) "Mix from ${mix.seedTitle}" else "Mix from this song",
                style = com.harmony.core.ui.theme.RoomType.title,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (choice == null && mix?.source.let { it == null || it == MixSource.OFFLINE }) {
                // Online mixes are off: the library is the only source, nothing to choose.
                Text(
                    "From your library" + if (mix != null) " · learns from skips" else "",
                    style = com.harmony.core.ui.theme.RoomType.bodySmall,
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Box {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClickLabel = "Choose where the mix comes from") { choosing = true }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            sourceName(source),
                            style = com.harmony.core.ui.theme.RoomType.labelSmall,
                            color = palette.accent,
                        )
                        Icon(
                            Icons.Rounded.ArrowDropDown,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            sourceLine(source),
                            style = com.harmony.core.ui.theme.RoomType.bodySmall,
                            color = palette.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                        for (option in listOf(MixSource.OFFLINE, MixSource.COMBINED, MixSource.ONLINE)) {
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(sourceName(option), style = com.harmony.core.ui.theme.RoomType.title)
                                        Text(sourceDescription(option), style = com.harmony.core.ui.theme.RoomType.bodySmall, color = palette.muted)
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = if (option == source) "Selected" else null,
                                        tint = if (option == source) palette.accent else androidx.compose.ui.graphics.Color.Transparent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                onClick = {
                                    choosing = false
                                    if (option != source) onChoose(option)
                                },
                            )
                        }
                    }
                }
            }
        }
        Text(
            if (mix != null) "Stop mix" else "Start mix",
            style = com.harmony.core.ui.theme.RoomType.labelSmall,
            color = palette.accent,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .wrapContentHeight()
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    role = Role.Button,
                    onClickLabel = if (mix != null) "Stop mix" else "Start a mix from this song",
                    onClick = if (mix != null) onStop else onStart,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

private fun sourceName(source: MixSource) = when (source) {
    MixSource.OFFLINE -> "Library"
    MixSource.COMBINED -> "Combined"
    MixSource.ONLINE -> "Online"
}

/** After the source's name on the card: what it means, briefly. */
private fun sourceLine(source: MixSource) = when (source) {
    MixSource.OFFLINE -> " · your songs only"
    MixSource.COMBINED -> " · library + YouTube Music"
    MixSource.ONLINE -> " · YouTube Music picks"
}

private fun sourceDescription(source: MixSource) = when (source) {
    MixSource.OFFLINE -> "Your own songs only. Works offline, nothing is asked online"
    MixSource.COMBINED -> "Your library, with about one YouTube Music pick in three"
    MixSource.ONLINE -> "Only songs YouTube Music recommends, each as soon as it's ready"
}

/**
 * Compact Smart Shuffle quick-steering row inside the Queue sheet, so
 * listeners can adjust energy, mood, refresh picks, or open full tuning while
 * watching the upcoming list update directly below.
 */
@Composable
private fun QueueSmartBar(
    controls: QueueSmartControls,
    mixActive: Boolean,
    palette: PlayerPalette,
) {
    val smartActive = controls.shuffleMode == ShuffleMode.SMART ||
        controls.shuffleMode == ShuffleMode.JOURNEY ||
        mixActive
    var moodMenuOpen by remember { mutableStateOf(false) }

    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!smartActive) {
            QueueQuickChip(
                label = "Smart Shuffle",
                selected = false,
                palette = palette,
                icon = Icons.Rounded.AutoAwesome,
                onClick = { controls.onSelectMode(ShuffleMode.SMART) },
            )
            QueueQuickChip(
                label = "Tune",
                selected = false,
                palette = palette,
                icon = Icons.Rounded.Tune,
                onClick = controls.onOpenTune,
            )
        } else {
            val modeLabel = if (controls.journeyProgress != null) {
                "Journey · ${(controls.journeyProgress * 100).toInt().coerceIn(0, 100)}%"
            } else {
                "Smart · ${smartStyleShortName(controls.style)}"
            }
            QueueQuickChip(
                label = modeLabel,
                selected = true,
                palette = palette,
                icon = Icons.Rounded.AutoAwesome,
                onClick = controls.onOpenTune,
            )
            QueueQuickChip(
                label = "Calmer",
                selected = controls.energy != null && controls.energy < 0.4f,
                palette = palette,
                icon = Icons.Rounded.Bedtime,
                onClick = { controls.onEnergy(steppedEnergy(controls.energy, livelier = false)) },
            )
            QueueQuickChip(
                label = "Livelier",
                selected = controls.energy != null && controls.energy > 0.6f,
                palette = palette,
                icon = Icons.Rounded.Bolt,
                onClick = { controls.onEnergy(steppedEnergy(controls.energy, livelier = true)) },
            )
            Box {
                val moodLabel = controls.mood?.let(::moodDisplayName) ?: "Mood"
                QueueQuickChip(
                    label = moodLabel,
                    selected = controls.mood != null,
                    palette = palette,
                    trailingIcon = Icons.Rounded.ArrowDropDown,
                    onClick = { moodMenuOpen = true },
                )
                DropdownMenu(
                    expanded = moodMenuOpen,
                    onDismissRequest = { moodMenuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Any mood") },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = if (controls.mood == null) "Selected" else null,
                                tint = if (controls.mood == null) palette.accent else androidx.compose.ui.graphics.Color.Transparent,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            moodMenuOpen = false
                            controls.onMood(null)
                        },
                    )
                    SteerMoods.forEach { (mood, labelRes) ->
                        DropdownMenuItem(
                            text = { Text(androidx.compose.ui.res.stringResource(labelRes)) },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = if (controls.mood == mood) "Selected" else null,
                                    tint = if (controls.mood == mood) palette.accent else androidx.compose.ui.graphics.Color.Transparent,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = {
                                moodMenuOpen = false
                                controls.onMood(mood)
                            },
                        )
                    }
                }
            }
            QueueQuickChip(
                label = "Refresh",
                selected = false,
                palette = palette,
                icon = Icons.Rounded.Refresh,
                contentDesc = "Refresh upcoming picks",
                onClick = controls.onRegenerate,
            )
            QueueQuickChip(
                label = "Tune",
                selected = false,
                palette = palette,
                icon = Icons.Rounded.Tune,
                onClick = controls.onOpenTune,
            )
        }
    }
}

@Composable
private fun QueueQuickChip(
    label: String,
    selected: Boolean,
    palette: PlayerPalette,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    trailingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    contentDesc: String? = null,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) palette.accent.copy(alpha = 0.16f) else palette.control,
        contentColor = if (selected) palette.accent else palette.ink,
        border = BorderStroke(1.dp, if (selected) palette.accent.copy(alpha = 0.55f) else palette.controlEdge),
        modifier = Modifier
            .heightIn(min = 36.dp)
            .then(
                if (contentDesc != null) Modifier.semantics { contentDescription = contentDesc }
                else Modifier,
            ),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
            }
            Text(
                label,
                style = com.harmony.core.ui.theme.RoomType.labelSmall,
                maxLines = 1,
            )
            if (trailingIcon != null) {
                Icon(trailingIcon, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/**
 * The online side of a running mix, said in one line: what happens to the
 * music next ([OnlineProgress]): a song being prepared, playback that starts
 * by itself, or the library filling in, with the real reason. Under it, how
 * the song playing was found; each recommendation's own state is under
 * Details. "Save all" puts the online songs of the queue in the library.
 */
@Composable
private fun OnlineMixPanel(
    online: OnlineMixState,
    source: MixSource,
    upcomingEmpty: Boolean,
    palette: PlayerPalette,
    unkept: Int = 0,
    keepingCount: Int = 0,
    keptCount: Int = 0,
    totalOnline: Int = 0,
    onKeepAll: () -> Unit = {},
    onRetry: () -> Unit = {},
    onDropCandidate: (String) -> Unit = {},
) {
    var details by remember { mutableStateOf(false) }
    val currentProgress = online.progress()
    val status = statusLine(currentProgress, source, upcomingEmpty)
    val seedLine = (online.seed as? SeedStatus.Identified)?.let { seed ->
        when (seed.basis) {
            SeedBasis.KNOWN, SeedBasis.TAGS -> "Found on YouTube Music"
            SeedBasis.NAME -> "Found on YouTube Music from the file's name"
            SeedBasis.FINGERPRINT -> "Recognised by its sound, found on YouTube Music"
            SeedBasis.GUESS -> "Found by searching its name on YouTube Music"
            SeedBasis.ARTIST -> "Song not found: looser picks from the artist's radio"
            SeedBasis.GENRE -> "Song not found: looser picks by genre"
        }
    }
    val canRetry = currentProgress is OnlineProgress.Stopped ||
        online.candidates.any {
            it.stage == CandidateStage.RETRY_LATER ||
                it.stage == CandidateStage.HELD ||
                it.stage == CandidateStage.NOT_VERIFIED
        }
    val shown = online.candidates
        .filter { it.stage != CandidateStage.QUEUED && it.stage != CandidateStage.DROPPED }
        .take(6)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.control)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                status,
                style = com.harmony.core.ui.theme.RoomType.labelSmall,
                color = palette.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
            )
            if (canRetry) {
                Row(
                    Modifier
                        .padding(start = 6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClickLabel = "Retry online mix now", onClick = onRetry)
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = palette.accent, modifier = Modifier.size(14.dp))
                    Text(
                        "Retry",
                        style = com.harmony.core.ui.theme.RoomType.labelSmall,
                        color = palette.accent,
                        modifier = Modifier.padding(start = 3.dp),
                    )
                }
            }
            if (keepingCount > 0 && totalOnline > 0) {
                Row(
                    Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(12.dp), color = palette.accent, strokeWidth = 1.8.dp)
                    Text(
                        "Downloading $keptCount/$totalOnline…",
                        style = com.harmony.core.ui.theme.RoomType.labelSmall,
                        color = palette.accent,
                        modifier = Modifier.padding(start = 5.dp),
                    )
                }
            } else if (unkept > 0) {
                Text(
                    if (unkept == 1) "Download" else "Download all ($unkept)",
                    style = com.harmony.core.ui.theme.RoomType.labelSmall,
                    color = palette.accent,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClickLabel = "Save the online songs of the queue to your library", onClick = onKeepAll)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }

        // Inline subtle progress bar while searching or preparing the next online song.
        when (currentProgress) {
            is OnlineProgress.Preparing -> {
                val frac = currentProgress.progress
                if (frac != null) {
                    LinearProgressIndicator(
                        progress = { frac.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(50)),
                        color = palette.accent,
                        trackColor = palette.ink.copy(alpha = 0.12f),
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(50)),
                        color = palette.accent,
                        trackColor = palette.ink.copy(alpha = 0.12f),
                        gapSize = 0.dp,
                    )
                }
            }
            OnlineProgress.Finding -> {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .height(2.5.dp)
                        .clip(RoundedCornerShape(50)),
                    color = palette.accent,
                    trackColor = palette.ink.copy(alpha = 0.12f),
                    gapSize = 0.dp,
                )
            }
            else -> Unit
        }

        Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                seedLine.orEmpty(),
                style = com.harmony.core.ui.theme.RoomType.bodySmall,
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (shown.isNotEmpty()) {
                Text(
                    if (details) "Hide details" else "Details (${shown.size})",
                    style = com.harmony.core.ui.theme.RoomType.labelSmall,
                    color = palette.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClickLabel = if (details) "Hide each song's state" else "Show each song's state") { details = !details }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
        if (details) shown.forEach { c ->
            val droppable = c.stage == CandidateStage.FOUND ||
                c.stage == CandidateStage.PREPARING ||
                c.stage == CandidateStage.RETRY_LATER ||
                c.stage == CandidateStage.HELD ||
                c.stage == CandidateStage.READY ||
                c.stage == CandidateStage.NOT_VERIFIED
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    c.track.title + " · " + c.track.artist,
                    style = com.harmony.core.ui.theme.RoomType.bodySmall,
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stageLabel(c),
                    style = com.harmony.core.ui.theme.RoomType.bodySmall,
                    color = if (c.ready) palette.accent else palette.muted,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp),
                )
                if (droppable) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Skip ${c.track.title}",
                        tint = palette.muted,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button, onClickLabel = "Skip ${c.track.title}") {
                                onDropCandidate(c.videoId)
                            }
                            .padding(4.dp)
                            .size(16.dp),
                    )
                }
            }
        }
    }
}

/**
 * The one line that says what happens to the music: for an Online mix with
 * nothing queued after the song playing, that playback goes on by itself; when
 * nothing online can come, that the library plays on and why.
 */
/**
 * The mix line Now Playing and the mini player show, from the player's real
 * state: null with no mix, or a library-only one (nothing can wait or fail
 * there); otherwise what [statusLine] says, flagged as working while a song
 * is being found, prepared or queued.
 */
internal fun mixStatusFor(mix: MixState?, online: OnlineMixState, upcomingEmpty: Boolean): MixStatusUi? {
    if (mix == null || mix.source == MixSource.OFFLINE) return null
    val progress = online.progress()
    return MixStatusUi(statusLine(progress, mix.source, upcomingEmpty), working = progress !is OnlineProgress.Stopped)
}

internal fun statusLine(progress: OnlineProgress, source: MixSource, upcomingEmpty: Boolean): String {
    val startsByItself = if (upcomingEmpty) " · playback starts by itself when it's ready" else ""
    return when (progress) {
        OnlineProgress.Finding -> "Finding this song on YouTube Music…"
        is OnlineProgress.Preparing -> "Preparing “${progress.track.title}”" +
            (progress.progress?.let { " · ${(it * 100).toInt()}%" } ?: "…") + startsByItself
        is OnlineProgress.Ready -> "“${progress.track.title}” is ready and joins the queue next"
        OnlineProgress.Working -> "Getting the next online song ready…$startsByItself"
        is OnlineProgress.Stopped -> {
            val lead = if (source == MixSource.ONLINE) "The mix continues from your library" else "Your library plays on"
            val why = when (progress.reason) {
                StopReason.NOT_FOUND -> when (progress.detail) {
                    MatchVerdict.AMBIGUOUS.name -> "several recordings of this song match on YouTube Music"
                    MatchVerdict.UNCERTAIN.name -> "not sure which YouTube Music song this is"
                    else -> "this song isn't on YouTube Music"
                }
                StopReason.NO_CONNECTION -> "no connection to YouTube Music"
                StopReason.CATALOG_ERROR -> "YouTube Music's answer wasn't understood"
                StopReason.NEEDS_SIGN_IN -> "a download service needs sign-in or verification (open Downloads)"
                StopReason.WAITING_FOR_WIFI -> "online songs download on Wi-Fi only (Settings)"
                StopReason.HELD -> progress.detail ?: "downloads are on hold"
                StopReason.NONE_LEFT -> "no more recommendations could be downloaded"
            }
            "$lead · $why"
        }
    }
}

private fun stageLabel(c: OnlineCandidate): String = when (c.stage) {
    CandidateStage.FOUND -> "Waiting"
    CandidateStage.IN_LIBRARY -> "In your library"
    CandidateStage.PREPARING -> "Preparing" + (c.progress?.let { " ${(it * 100).toInt()}%" } ?: "…")
    CandidateStage.READY -> "Ready" + (c.detail?.let { " · $it" } ?: "")
    CandidateStage.QUEUED -> "In the queue"
    CandidateStage.NOT_AVAILABLE -> "Not available" + (c.detail?.let { " · $it" } ?: "")
    CandidateStage.NOT_VERIFIED -> "Not verified" + (c.detail?.let { " · $it" } ?: "")
    CandidateStage.RETRY_LATER -> (if (c.retryAtMillis != null) "Retrying soon" else "Gave up") +
        (c.detail?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
    CandidateStage.REJECTED_AUDIO -> "Rejected" + (c.detail?.let { " · $it" } ?: "")
    CandidateStage.HELD -> "Waiting" + (c.detail?.let { " · $it" } ?: "")
    CandidateStage.DROPPED -> if (c.detail == "skipped") "Skipped" else "Skipped artist"
}

@Composable
private fun QueueSectionLabel(
    label: String,
    palette: PlayerPalette,
    accent: Boolean = false,
) {
    Text(
        label.uppercase(),
        style = com.harmony.core.ui.theme.RoomType.micro,
        color = if (accent) palette.accent else palette.muted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp),
    )
}

/**
 * One upcoming track.
 *
 * Flatter and denser than Harmony's browse rows on purpose: in a queue you are
 * reading order and position, not shopping for a cover.
 */
@Composable
private fun QueueRow(
    title: String,
    artist: String,
    artworkUri: String?,
    durationMs: Long,
    palette: PlayerPalette,
    isDragging: Boolean,
    canMoveUp: Boolean,
    /** Queued by hand ("Play next"): it keeps its place ahead of shuffle and the mix. */
    picked: Boolean = false,
    /** True when this row is a prepared online mix track not yet saved in the library. */
    isOnline: Boolean = false,
    canMoveDown: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMeasured: (Int) -> Unit,
    modifier: Modifier = Modifier,
    dragModifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { onMeasured(it.height) }
            .background(
                if (isDragging) palette.control
                else androidx.compose.ui.graphics.Color.Transparent,
            )
            // This was missing: onClick was accepted as a parameter and
            // wired correctly at the call site, but nothing in this row
            // ever attached it to a gesture — so tapping a queued song did
            // nothing. The drag handle's own long-press-and-drag detector
            // lives on its own small Box below and only reacts to a long
            // press, so a plain tap here reaches this instead without the
            // two competing.
            .clickable(onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(vertical = 4.dp)
            .semantics {
                contentDescription = if (picked) "$title by $artist, you added it" else "$title by $artist"
                // Reordering by drag is impossible with a screen reader, so
                // the same two moves are exposed as explicit actions.
                customActions = buildList {
                    if (canMoveUp) add(CustomAccessibilityAction("Move up") { onMoveUp(); true })
                    if (canMoveDown) add(CustomAccessibilityAction("Move down") { onMoveDown(); true })
                    add(CustomAccessibilityAction("Remove from queue") { onRemove(); true })
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 48dp target around a 22dp glyph: the old handle was a bare icon and
        // fell well short of the minimum touch size.
        Box(
            Modifier
                .size(48.dp)
                .then(dragModifier),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.DragHandle,
                contentDescription = "Reorder $title",
                tint = palette.muted,
                modifier = Modifier.size(22.dp),
            )
        }
        Artwork(artworkUri, null, Modifier.size(48.dp), cornerRadius = 8.dp)
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(
                title,
                style = com.harmony.core.ui.theme.RoomType.title,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 1.dp),
            )
            Text(
                buildAnnotatedString {
                    if (picked) {
                        withStyle(SpanStyle(color = palette.accent, fontWeight = FontWeight.SemiBold)) { append("You added it") }
                        append("  ·  ")
                    }
                    if (isOnline) {
                        withStyle(SpanStyle(color = palette.accent, fontWeight = FontWeight.Medium)) { append("Online") }
                        append("  ·  ")
                    }
                    append("$artist · ${formatDuration(durationMs)}")
                },
                style = com.harmony.core.ui.theme.RoomType.bodySmall,
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 1.dp).then(if (picked) Modifier.testTag(QueueTags.pick(title)) else Modifier),
            )
        }
        trailing?.invoke()
        IconButton(onClick = onRemove, modifier = Modifier.size(48.dp)) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "Remove $title from queue",
                tint = palette.muted,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/** How keeping [song] stands, when it is an online song. */
private fun Map<String, KeepStatus>.of(song: Song): KeepStatus? =
    OnlineSongs.keyOf(song.uri)?.let(OnlineSongs::videoIdOf)?.let(::get)

/**
 * "Download": an online mix's song saved to the library, as real FLAC when a
 * download source has it. With [withLabel]
 * (the song playing) it is a text button that turns into "In library ✓";
 * in a queue row an icon that turns into a tick. A failure says why to a
 * screen reader and tries again on a tap.
 */
@Composable
private fun KeepButton(song: Song, status: KeepStatus?, palette: PlayerPalette, onKeep: (Song) -> Unit, withLabel: Boolean = false) {
    val description = when (status) {
        null -> "Download ${song.title} to your library, as FLAC when available"
        KeepStatus.Keeping -> "Downloading ${song.title} to your library"
        is KeepStatus.Kept -> "${song.title} is in your library"
        is KeepStatus.Failed -> "Not downloaded: ${status.reason}. Tap to try again"
    }
    val enabled = status == null || status is KeepStatus.Failed
    if (withLabel) {
        Row(
            Modifier
                .padding(start = 8.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = description) { onKeep(song) }
                .semantics { contentDescription = description }
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (status) {
                KeepStatus.Keeping -> CircularProgressIndicator(Modifier.size(14.dp), color = palette.accent, strokeWidth = 2.dp)
                is KeepStatus.Kept -> Icon(Icons.Rounded.LibraryAddCheck, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                is KeepStatus.Failed -> Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = palette.muted, modifier = Modifier.size(16.dp))
                null -> Icon(Icons.Rounded.LibraryAdd, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.padding(start = 5.dp).widthIn(max = 180.dp)) {
                Text(
                    when (status) {
                        null -> "Download"
                        KeepStatus.Keeping -> "Downloading…"
                        is KeepStatus.Kept -> "In your library"
                        is KeepStatus.Failed -> "Not downloaded · Try again"
                    },
                    style = com.harmony.core.ui.theme.RoomType.labelSmall,
                    color = if (status is KeepStatus.Failed) palette.muted else palette.accent,
                    maxLines = 1,
                )
                // Why, on screen too, not only to a screen reader.
                if (status is KeepStatus.Failed) {
                    Text(
                        status.reason,
                        style = com.harmony.core.ui.theme.RoomType.caption,
                        color = palette.muted,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        }
        return
    }
    // Saved: say where it went, in words, not only with a changed glyph.
    AnimatedContent(
        targetState = status is KeepStatus.Kept,
        transitionSpec = { (fadeIn(tween(220)) + scaleIn(initialScale = 0.85f)).togetherWith(fadeOut(tween(120))) },
        label = "keep-row",
    ) { kept ->
        if (kept) {
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .semantics { contentDescription = description }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.LibraryAddCheck, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                Text("In your library", style = com.harmony.core.ui.theme.RoomType.labelSmall, color = palette.accent, modifier = Modifier.padding(start = 4.dp))
            }
        } else {
            IconButton(
                onClick = { onKeep(song) },
                enabled = enabled,
                modifier = Modifier
                    .size(48.dp)
                    .semantics { contentDescription = description },
            ) {
                when (status) {
                    KeepStatus.Keeping -> CircularProgressIndicator(Modifier.size(18.dp), color = palette.accent, strokeWidth = 2.dp)
                    is KeepStatus.Failed -> Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = palette.muted, modifier = Modifier.size(20.dp))
                    else -> Icon(Icons.Rounded.LibraryAdd, contentDescription = null, tint = palette.ink, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun QueueEmptyState(palette: PlayerPalette) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 34.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = palette.muted,
            modifier = Modifier.size(28.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "Nothing up next",
            style = com.harmony.core.ui.theme.RoomType.nameM,
            color = palette.ink,
        )
        Text(
            "Harmony stops after this song. Start a mix from this song, or add songs with Play next.",
            style = com.harmony.core.ui.theme.RoomType.bodySmall,
            textAlign = TextAlign.Center,
            color = palette.muted,
        )
    }
}

/** Re-aims a drop when the queue changed during the drag. */
internal object QueueDrop {
    /**
     * Where [dragged] goes in [now] (the player's upcoming keys as they are),
     * given the order the user saw at the drop ([shown], with [dragged] at
     * [droppedAt]): right after the row it was dropped under, or right before
     * the row it was dropped above when it went to the top. Null when the
     * dragged song is no longer queued.
     */
    fun retarget(now: List<Long>, dragged: Long, shown: List<Long>, droppedAt: Int): Pair<Int, Int>? {
        val from = now.indexOf(dragged)
        if (from < 0) return null
        val without = now.filter { it != dragged }
        val after = shown.getOrNull(droppedAt - 1)?.let { without.indexOf(it) }?.takeIf { it >= 0 }
        val before = shown.getOrNull(droppedAt + 1)?.let { without.indexOf(it) }?.takeIf { it >= 0 }
        val to = when {
            droppedAt == 0 -> 0
            after != null -> after + 1
            before != null -> before
            else -> without.size
        }
        return from to to.coerceIn(0, now.lastIndex)
    }
}
