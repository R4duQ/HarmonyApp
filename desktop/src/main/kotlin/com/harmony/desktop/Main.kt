package com.harmony.desktop

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.harmony.desktop.ui.HarmonyDesktopApp
import com.harmony.desktop.ui.WindowChrome
import java.awt.Cursor
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle

fun main() {
    AppDirs.startFileLog()
    val app = DesktopApp.create()
    application {
        val state = rememberWindowState(size = DpSize(1280.dp, 820.dp))
        // No system frame: Harmony draws its own title bar (as designed), and
        // moves, resizes and maximizes the window itself.
        Window(
            onCloseRequest = { app.close(); exitApplication() },
            title = "Harmony",
            icon = androidx.compose.ui.res.painterResource("harmony-icon.png"),
            state = state,
            undecorated = true,
        ) {
            window.minimumSize = java.awt.Dimension(1100, 700)
            val maximized = state.placement == WindowPlacement.Maximized
            val chrome = WindowChrome(
                maximized = maximized,
                onMinimize = { state.isMinimized = true },
                onToggleMaximize = { toggleMaximized(window, state) },
                onClose = { app.close(); exitApplication() },
                dragArea = Modifier.moveWindow(window, state),
            )
            Box(Modifier.fillMaxSize()) {
                HarmonyDesktopApp(app, chrome)
                if (!maximized) ResizeEdges(window)
            }
        }
    }
}

/** Maximized fills the screen without covering the taskbar. */
private fun toggleMaximized(window: ComposeWindow, state: WindowState) {
    if (state.placement == WindowPlacement.Maximized) {
        state.placement = WindowPlacement.Floating
    } else {
        window.maximizedBounds = window.graphicsConfiguration?.let { gc ->
            val screen = gc.bounds
            val insets = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(gc)
            Rectangle(screen.x + insets.left, screen.y + insets.top, screen.width - insets.left - insets.right, screen.height - insets.top - insets.bottom)
        } ?: GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        state.placement = WindowPlacement.Maximized
    }
}

/** Dragging moves the window (a maximized one comes back to its size first); a double click maximizes it. */
private fun Modifier.moveWindow(window: ComposeWindow, state: WindowState): Modifier = pointerInput(Unit) {
    var lastDown = 0L
    awaitEachGesture {
        val down = awaitFirstDown()
        val now = System.currentTimeMillis()
        if (now - lastDown < 400) {
            lastDown = 0L
            toggleMaximized(window, state)
            return@awaitEachGesture
        }
        lastDown = now
        val start = MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
        var origin = window.location
        var restored = false
        drag(down.id) { change ->
            change.consume()
            val p = MouseInfo.getPointerInfo()?.location ?: return@drag
            if (!restored && state.placement == WindowPlacement.Maximized) {
                // Restore under the mouse, keeping its place along the bar.
                val fraction = (start.x - window.x).toDouble() / window.width
                state.placement = WindowPlacement.Floating
                restored = true
                origin = Point((p.x - window.width * fraction).toInt(), p.y - 26)
                window.location = origin
                return@drag
            }
            window.setLocation(origin.x + p.x - start.x, origin.y + p.y - start.y)
        }
    }
}

/** Thin edges and corners that resize the window, since it has no system frame. */
@Composable
private fun ResizeEdges(window: ComposeWindow) {
    val e = 5.dp
    Box(Modifier.fillMaxSize()) {
        Edge(window, Modifier.align(Alignment.CenterStart).width(e).fillMaxHeight(), Cursor.W_RESIZE_CURSOR, left = true)
        Edge(window, Modifier.align(Alignment.CenterEnd).width(e).fillMaxHeight(), Cursor.E_RESIZE_CURSOR, right = true)
        Edge(window, Modifier.align(Alignment.TopCenter).height(e).fillMaxWidth(), Cursor.N_RESIZE_CURSOR, top = true)
        Edge(window, Modifier.align(Alignment.BottomCenter).height(e).fillMaxWidth(), Cursor.S_RESIZE_CURSOR, bottom = true)
        Edge(window, Modifier.align(Alignment.TopStart).size(e * 2), Cursor.NW_RESIZE_CURSOR, left = true, top = true)
        Edge(window, Modifier.align(Alignment.TopEnd).size(e * 2), Cursor.NE_RESIZE_CURSOR, right = true, top = true)
        Edge(window, Modifier.align(Alignment.BottomStart).size(e * 2), Cursor.SW_RESIZE_CURSOR, left = true, bottom = true)
        Edge(window, Modifier.align(Alignment.BottomEnd).size(e * 2), Cursor.SE_RESIZE_CURSOR, right = true, bottom = true)
    }
}

@Composable
private fun Edge(window: ComposeWindow, modifier: Modifier, cursor: Int, left: Boolean = false, right: Boolean = false, top: Boolean = false, bottom: Boolean = false) {
    Box(
        modifier
            .pointerHoverIcon(PointerIcon(Cursor(cursor)))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val start = MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
                    val b = window.bounds
                    val min = window.minimumSize
                    drag(down.id) { change ->
                        change.consume()
                        val p = MouseInfo.getPointerInfo()?.location ?: return@drag
                        val dx = p.x - start.x
                        val dy = p.y - start.y
                        var x = b.x
                        var y = b.y
                        var w = b.width
                        var h = b.height
                        if (right) w = maxOf(min.width, b.width + dx)
                        if (bottom) h = maxOf(min.height, b.height + dy)
                        if (left) { w = maxOf(min.width, b.width - dx); x = b.x + b.width - w }
                        if (top) { h = maxOf(min.height, b.height - dy); y = b.y + b.height - h }
                        window.setBounds(x, y, w, h)
                    }
                }
            },
    )
}
