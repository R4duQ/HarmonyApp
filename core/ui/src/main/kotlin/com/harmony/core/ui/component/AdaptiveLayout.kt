package com.harmony.core.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Harmony's screens were designed as single phone columns. On a tablet they
 * work, but stretched across 800 to 1300dp a row of text becomes hard to
 * follow and the bottom bar sits far from the hands. These helpers decide when
 * the tablet layout applies and keep columns at a readable width.
 */

/** Material's "medium" width class starts here. */
private const val WIDE_MIN_WIDTH_DP = 600

/** Material's "expanded" width class starts here (larger tablets & unfolded foldables). */
private const val EXPANDED_MIN_WIDTH_DP = 840

/**
 * A phone turned sideways is also 600dp+ wide but only ~360-410dp tall: too
 * short for a side rail of destinations, and its own landscape layouts
 * already cover it. Requiring some height keeps this to tablets.
 */
private const val WIDE_MIN_HEIGHT_DP = 480

/** Pure predicate so tablet breakpoint classification can be unit tested cleanly. */
fun isWideWindowSize(widthDp: Int, heightDp: Int): Boolean =
    widthDp >= WIDE_MIN_WIDTH_DP && heightDp >= WIDE_MIN_HEIGHT_DP

/** Pure predicate for multi-column expanded tablet/landscape layouts. */
fun isExpandedWindowSize(widthDp: Int, heightDp: Int): Boolean =
    widthDp >= EXPANDED_MIN_WIDTH_DP && heightDp >= WIDE_MIN_HEIGHT_DP

/** Whether the window is tablet-sized: detached side rail, multi-column layouts. */
@Composable
fun isWideWindow(): Boolean {
    val configuration = LocalConfiguration.current
    return isWideWindowSize(configuration.screenWidthDp, configuration.screenHeightDp)
}

/** Whether the window is wide enough for two-pane / 2-column song & dashboard grids. */
@Composable
fun isExpandedWindow(): Boolean {
    val configuration = LocalConfiguration.current
    return isExpandedWindowSize(configuration.screenWidthDp, configuration.screenHeightDp)
}

/** The widest a single column of content grows on a tablet. */
val ReadableContentMaxWidth: Dp = 880.dp

/** Maximum content width for browse, dashboard, and multi-column grid screens on tablets. */
val TabletPageMaxWidth: Dp = 1120.dp

/** Floating width cap for the detached tablet mini player. */
val TabletMiniPlayerMaxWidth: Dp = 560.dp

/**
 * Centres [content] in a column no wider than [maxWidth]. The page around it
 * keeps the shell's field colour, so the margins read as the same surface.
 * On a phone the column is narrower than [maxWidth] and nothing changes.
 */
@Composable
fun ReadableWidth(
    maxWidth: Dp = ReadableContentMaxWidth,
    content: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(
            Modifier
                .fillMaxHeight()
                .widthIn(max = maxWidth)
                .fillMaxWidth(),
        ) {
            content()
        }
    }
}
