package com.harmony.desktop.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * A row of the queue being dragged by its handle. The gesture belongs to the
 * list, not to the row: the row may scroll out of sight under the pointer
 * while the list turns, and what moves is a copy drawn over the list.
 */
@Stable
internal class QueueDrag(private val list: LazyListState) {
    /** The dragged row's key; null while nothing is dragged. */
    var key by mutableStateOf<String?>(null)
        private set
    /** Where the copy's top edge is, in the list. */
    var top by mutableFloatStateOf(0f)
        private set
    private var height = 0
    private var grabbed = 0f

    /** The row the dragged one would take the place of. */
    val over: String? by derivedStateOf { if (key == null) null else rowAt(top + height / 2f, near = true)?.key as? String }

    fun rowAt(y: Float, near: Boolean = false): LazyListItemInfo? {
        val rows = list.layoutInfo.visibleItemsInfo.filter { (it.key as? String)?.startsWith(ROW) == true }
        return rows.firstOrNull { y >= it.offset && y < it.offset + it.size }
            ?: if (near) rows.minByOrNull { abs(it.offset + it.size / 2f - y) } else null
    }

    fun start(row: LazyListItemInfo, y: Float) {
        height = row.size
        grabbed = y - row.offset
        top = row.offset.toFloat()
        key = row.key as String
    }

    fun move(y: Float) {
        top = y - grabbed
    }

    fun end() {
        key = null
    }

    /** Turns the list while the row is held near its top or bottom edge. */
    suspend fun scrollAtEdges(edge: Float, step: Float) {
        while (true) {
            withFrameNanos { }
            val info = list.layoutInfo
            val above = info.viewportStartOffset + edge - top
            val below = top + height - (info.viewportEndOffset - edge)
            val by = if (above > 0) -above else if (below > 0) below else 0f
            if (by != 0f) list.scrollBy((by / edge).coerceIn(-1f, 1f) * step)
        }
    }

    companion object {
        const val ROW = "q_"
    }
}

/** Drags the rows of [drag]'s list by their handles; [onDrop] gets the keys of the row and of the one whose place it takes. */
internal fun Modifier.dragRows(drag: QueueDrag, onDrop: (from: String, to: String) -> Unit): Modifier = pointerInput(drag) {
    awaitEachGesture {
        // Before the rows see it, so a drag doesn't end as a click on one.
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.position.x !in 6.dp.toPx()..36.dp.toPx()) return@awaitEachGesture
        val row = drag.rowAt(down.position.y) ?: return@awaitEachGesture
        try {
            while (true) {
                val ch = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                if (drag.key == null && ch.pressed && abs(ch.position.y - down.position.y) > viewConfiguration.touchSlop) drag.start(row, down.position.y)
                val from = drag.key
                if (from != null) {
                    ch.consume()
                    if (ch.pressed) drag.move(ch.position.y)
                    else drag.over?.let { to -> if (to != from) onDrop(from, to) }
                }
                if (!ch.pressed) break
            }
        } finally {
            drag.end()
        }
    }
}
