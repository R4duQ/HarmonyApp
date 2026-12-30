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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.harmony.desktop.ui.HarmonyDesktopApp
import com.harmony.desktop.ui.WindowChrome
import java.awt.Cursor
import java.awt.GraphicsEnvironment
import java.awt.KeyEventDispatcher
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle

fun main() {
    AppDirs.startFileLog()
    val app = DesktopApp.create()
    application {
        // A display smaller than the window's usual size (a 1366x768 laptop at 125%,
        // say): the window starts, and may shrink to, the size of the display.
        val screen = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
        val size = DpSize(minOf(1280, screen.width).dp, minOf(820, screen.height).dp)
        val fits = screen.width >= 1280 + 96 && screen.height >= 820 + 96
        val state = rememberWindowState(
            size = size,
            position = if (fits) WindowPosition.PlatformDefault else WindowPosition(
                (screen.x + (screen.width - size.width.value.toInt()) / 2).dp,
                (screen.y + (screen.height - size.height.value.toInt()) / 2).dp,
            ),
        )
        // With the native frame (Windows), the window is framed before it shows,
        // so Windows animates its opening too; it shows after a moment regardless.
        val native = NativeWindow.available
        var visible by remember { mutableStateOf(!native) }
        if (native) LaunchedEffect(Unit) { delay(2_500); visible = true }
        // The window goes at once; saving and letting go of the phones (adb can take seconds) finish behind it.
        var quitting by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        val quit = {
            if (!quitting) {
                quitting = true
                scope.launch {
                    withContext(Dispatchers.IO) { app.close() }
                    exitApplication()
                }
            }
        }
        // The framed window's handle, once the native frame is on.
        var hwnd by remember { mutableStateOf(0L) }
        // Full screen (F11). Framed, Windows' way (NativeWindow); otherwise Compose's.
        var nativeFull by remember { mutableStateOf(false) }
        var beforeFull by remember { mutableStateOf(WindowPlacement.Floating) }
        val fullScreen = if (hwnd != 0L) nativeFull else state.placement == WindowPlacement.Fullscreen
        val toggleFullScreen = {
            if (hwnd != 0L) {
                if (NativeWindow.fullScreen(hwnd, !nativeFull)) nativeFull = !nativeFull
            } else if (state.placement == WindowPlacement.Fullscreen) {
                state.placement = beforeFull
            } else {
                beforeFull = state.placement
                state.placement = WindowPlacement.Fullscreen
            }
        }
        // Harmony draws its own title bar (as designed). On Windows the frame is
        // Windows' own, hidden (NativeWindow): rounded corners, shadow, its
        // animations, Snap. Without it, the window moves, resizes and maximizes itself.
        Window(
            onCloseRequest = quit,
            title = AppDirs.appName,
            state = state,
            visible = visible && !quitting,
            undecorated = true,
            onPreviewKeyEvent = { e -> com.harmony.desktop.ui.Shortcuts.handler?.invoke(e) ?: false },
            onKeyEvent = { e -> com.harmony.desktop.ui.Shortcuts.fallback?.invoke(e) ?: false },
        ) {
            // Once: setting it again would grow a window that is smaller (maximized or
            // full screen on a small display) back to it.
            remember { window.minimumSize = java.awt.Dimension(minOf(1100, screen.width), minOf(700, screen.height)) }
            // F11, taken before anything in the window sees it: it works whatever has
            // the keyboard there (Compose's own key events need its content focused).
            val toggle by rememberUpdatedState(toggleFullScreen)
            DisposableEffect(Unit) {
                val held = booleanArrayOf(false) // Held down, F11 repeats: only the first press counts.
                val f11 = KeyEventDispatcher { e ->
                    if (e.keyCode != KeyEvent.VK_F11) return@KeyEventDispatcher false
                    if (e.id == KeyEvent.KEY_PRESSED && !held[0]) toggle()
                    held[0] = e.id == KeyEvent.KEY_PRESSED
                    true
                }
                val keys = KeyboardFocusManager.getCurrentKeyboardFocusManager()
                keys.addKeyEventDispatcher(f11)
                onDispose { keys.removeKeyEventDispatcher(f11) }
            }
            // Every size drawn on its own (desktop/tools/icons.py): Windows picks the one
            // for the title bar, the taskbar and Alt+Tab at the display's scale.
            remember { window.iconImages = harmonyIcons() }
            if (native) LaunchedEffect(Unit) {
                if (!window.isDisplayable) window.addNotify()
                val handle = window.windowHandle.takeIf { it != 0L } ?: runCatching { NativeWindow.findFrame() }.getOrDefault(0L)
                if (NativeWindow.tryInstall(handle)) hwnd = handle
                visible = true
            }
            val maximized = state.placement == WindowPlacement.Maximized
            val floatingWidth = remember { intArrayOf(size.width.value.toInt()) }
            if (state.placement == WindowPlacement.Floating && window.width > 0) {
                floatingWidth[0] = window.width
            }
            val framed = hwnd != 0L
            val chrome = if (framed) {
                WindowChrome(
                    maximized = maximized,
                    onMinimize = { NativeWindow.command(hwnd, NativeWindow.MINIMIZE) },
                    onToggleMaximize = { NativeWindow.command(hwnd, if (maximized) NativeWindow.RESTORE else NativeWindow.MAXIMIZE) },
                    onClose = quit,
                    dragArea = Modifier,
                    reportCaption = { NativeWindow.setCaption(hwnd, it) },
                    reportHole = { i, r -> NativeWindow.setHole(hwnd, i, r.left.toInt(), r.top.toInt(), r.right.roundUp(), r.bottom.roundUp()) },
                    fullScreen = fullScreen,
                    onToggleFullScreen = toggleFullScreen,
                )
            } else {
                WindowChrome(
                    maximized = maximized,
                    onMinimize = { state.isMinimized = true },
                    onToggleMaximize = {
                        if (state.placement == WindowPlacement.Floating && window.width > 0) floatingWidth[0] = window.width
                        toggleMaximized(window, state)
                    },
                    onClose = quit,
                    dragArea = if (fullScreen) Modifier else Modifier.moveWindow(window, state, floatingWidth),
                    fullScreen = fullScreen,
                    onToggleFullScreen = toggleFullScreen,
                )
            }
            Box(Modifier.fillMaxSize()) {
                HarmonyDesktopApp(app, chrome)
                if (!maximized && !fullScreen && !framed) ResizeEdges(window)
            }
        }
    }
}

private fun harmonyIcons(): List<java.awt.Image> = listOf(16, 20, 24, 32, 40, 48, 64, 96, 128, 256).mapNotNull { size ->
    runCatching { NativeWindow::class.java.getResourceAsStream("/icons/harmony-$size.png")?.use { javax.imageio.ImageIO.read(it) } }.getOrNull()
}

private fun Float.roundUp(): Int = kotlin.math.ceil(this).toInt()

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
private fun Modifier.moveWindow(window: ComposeWindow, state: WindowState, floatingWidth: IntArray): Modifier = pointerInput(Unit) {
    var lastDownNs = 0L
    awaitEachGesture {
        val down = awaitFirstDown()
        val nowNs = System.nanoTime()
        if (lastDownNs != 0L && nowNs - lastDownNs < 400_000_000L) {
            lastDownNs = 0L
            if (state.placement == WindowPlacement.Floating && window.width > 0) {
                floatingWidth[0] = window.width
            }
            toggleMaximized(window, state)
            return@awaitEachGesture
        }
        lastDownNs = nowNs
        if (state.placement == WindowPlacement.Floating && window.width > 0) {
            floatingWidth[0] = window.width
        }
        var start = MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
        var origin = window.location
        var restored = false
        drag(down.id) { change ->
            change.consume()
            val p = MouseInfo.getPointerInfo()?.location ?: return@drag
            if (!restored && state.placement == WindowPlacement.Maximized) {
                // Restore under the mouse, keeping its place along the bar.
                val maxWidth = window.width.coerceAtLeast(1)
                val fraction = ((start.x - window.x).toDouble() / maxWidth).coerceIn(0.0, 1.0)
                val targetWidth = floatingWidth[0].takeIf { it > 0 }
                    ?: state.size.width.value.toInt().coerceAtLeast(1)
                state.placement = WindowPlacement.Floating
                restored = true
                start = p
                origin = Point((p.x - targetWidth * fraction).toInt(), p.y - 26)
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
