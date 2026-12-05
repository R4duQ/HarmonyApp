package com.harmony.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.harmony.desktop.player.Art
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The curves of the Figma motion: ease out, ease in and out, the bouncy and the gentle spring. */
internal val EaseOut: Easing = CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)
internal val EaseInOut: Easing = CubicBezierEasing(0.645f, 0.045f, 0.355f, 1f)
internal val Bouncy: Easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
internal val Gentle: Easing = CubicBezierEasing(0.22f, 1.25f, 0.36f, 1f)
internal val Grow: Easing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1f)

/** One keyframe segment: [from] before [t0], [to] after [t1], eased between. Times in seconds. */
internal fun seg(t: Float, t0: Float, t1: Float, from: Float, to: Float, e: Easing = EaseOut): Float {
    if (t <= t0) return from
    if (t >= t1) return to
    return from + (to - from) * e.transform((t - t0) / (t1 - t0))
}

/** Two segments back to back: [a] to [b] by [t1], then to [c] by [t2]. */
internal fun seg2(t: Float, t0: Float, t1: Float, t2: Float, a: Float, b: Float, c: Float, e1: Easing = EaseOut, e2: Easing = EaseOut): Float =
    if (t < t1) seg(t, t0, t1, a, b, e1) else seg(t, t1, t2, b, c, e2)

/** A timeline in seconds that runs from 0 to [end] each time it's started; idle it sits past the end. */
@Stable
class Timeline(private val scope: CoroutineScope, private val end: Float) {
    private val clock = Animatable(end + 1f)
    val t: Float get() = clock.value
    val running: Boolean get() = clock.value <= end

    fun start(from: Float = 0f, after: suspend () -> Unit = {}) {
        scope.launch {
            clock.snapTo(from)
            clock.animateTo(end, tween(((end - from) * 1000).toInt().coerceAtLeast(1), easing = LinearEasing))
            clock.snapTo(end + 1f)
            after()
        }
    }
}

@Composable
internal fun rememberTimeline(end: Float): Timeline {
    val scope = rememberCoroutineScope()
    return remember { Timeline(scope, end) }
}

/** A popover row coming in after the panel: up 6 and in, 45 ms after the one above (Figma "Signal path", "Volume and sound"). */
internal fun Modifier.rise(t: Float, k: Int): Modifier = graphicsLayer {
    val s = 0.14f + k * 0.045f
    alpha = seg(t, s, s + 0.2f, 0f, 1f)
    translationY = seg(t, s, s + 0.24f, 6f, 0f) * density
}

/** The panel itself: in, up 14 and from 97 %. */
internal fun Modifier.popIn(t: Float): Modifier = graphicsLayer {
    alpha = seg(t, 0f, 0.17f, 0f, 1f)
    translationY = seg(t, 0f, 0.32f, 14f, 0f) * density
    val k = seg(t, 0f, 0.32f, 0.97f, 1f)
    scaleX = k; scaleY = k
    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 1f)
}

/** A short message over the player's right end ("Added to queue", "Radio on"). */
data class Toast(val text: String, val icon: ImageVector, val id: Long = System.nanoTime())

/** A cover flying from a song row into the queue button. */
data class Flight(val art: Art?, val from: Offset, val id: Long = System.nanoTime())

/**
 * The player's effects that cross the window: the toast, a cover flying to
 * the queue, the queue button's bump when it lands, and where the player's
 * buttons are (the popovers open above them).
 */
@Stable
class PlayerFx {
    var toast by mutableStateOf<Toast?>(null)
    var flight by mutableStateOf<Flight?>(null)
    var queueBump by mutableIntStateOf(0)
    var queueAdded by mutableIntStateOf(0)
    var queueAnchor by mutableStateOf(Rect.Zero)
    var signalAnchor by mutableStateOf(Rect.Zero)
    var volumeAnchor by mutableStateOf(Rect.Zero)
    var moreAnchor by mutableStateOf(Rect.Zero)
    var playerTop by mutableStateOf(0f)

    fun toast(text: String, icon: ImageVector) {
        toast = Toast(text, icon)
    }

    /** "Add to queue": the cover flies from [from] (window pixels), then the button bumps and the toast says it. */
    fun addedToQueue(art: Art?, from: Offset?, title: String, count: Int = 1) {
        queueAdded = count
        val label = if (count == 1) "Added to queue · $title" else "Added $count songs to queue"
        if (from != null && queueAnchor != Rect.Zero) {
            flight = Flight(art, from)
            pendingToast = label
        } else {
            queueBump++
            toast(label, RichIcons.Playlist)
        }
    }

    internal var pendingToast: String? = null

    /** The flight reached the button. */
    internal fun landed() {
        flight = null
        queueBump++
        pendingToast?.let { toast(it, RichIcons.Playlist) }
        pendingToast = null
    }
}

val LocalPlayerFx = staticCompositionLocalOf { PlayerFx() }

/** Seconds from a dp value, for the toasts' and flights' sizes. */
internal val FlightSize = 40.dp
