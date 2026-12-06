package com.harmony.desktop

import java.io.File
import java.util.logging.Logger

/**
 * Harmony for Windows' window frame, in Rust (native/harmonywindow): the
 * window gets Windows' own rounded corners, shadow and animations (opening,
 * minimizing, maximizing, restoring), and Windows moves, snaps and resizes it
 * from the app's own title bar. F11 makes it full screen.
 *
 * Absent (another system, or the library missing), [available] is false and
 * the window does all of that itself, as before.
 */
object NativeWindow {
    private val log = Logger.getLogger("com.harmony.NativeWindow")

    const val MINIMIZE = 0
    const val MAXIMIZE = 1
    const val RESTORE = 2
    const val CLOSE = 3

    /** The title bar's holes: the parts that stay the app's own. */
    const val HOLE_SEARCH = 0
    const val HOLE_CAPTION_BUTTONS = 1
    /** Back and forward. */
    const val HOLE_NAV = 2

    val available: Boolean by lazy {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return@lazy false
        if (System.getProperty("harmony.nativeFrame") == "off") return@lazy false
        runCatching {
            val dir = System.getProperty("compose.application.resources.dir")
            val dll = dir?.let { File(it, "harmonywindow.dll") }
            if (dll != null && dll.isFile) System.load(dll.absolutePath) else System.loadLibrary("harmonywindow")
            true
        }.getOrElse {
            log.warning("No native window frame: $it")
            false
        }
    }

    @JvmStatic external fun install(hwnd: Long): Int

    @JvmStatic external fun findFrame(): Long

    @JvmStatic external fun setCaption(hwnd: Long, height: Int)

    @JvmStatic external fun setHole(hwnd: Long, index: Int, left: Int, top: Int, right: Int, bottom: Int)

    @JvmStatic external fun command(hwnd: Long, cmd: Int): Int

    @JvmStatic external fun setFullscreen(hwnd: Long, on: Int): Int

    /** Full screen on or off (F11): true when the window is now as asked. */
    fun fullScreen(hwnd: Long, on: Boolean): Boolean {
        val ok = runCatching { setFullscreen(hwnd, if (on) 1 else 0) != 0 }.getOrElse {
            log.warning("Full screen failed: $it")
            false
        }
        if (ok) log.info(if (on) "Full screen on" else "Full screen off") else log.warning("Full screen could not be turned ${if (on) "on" else "off"}")
        return ok
    }

    /** Frames the window [hwnd] is in; false when it can't (then the app does it all itself). */
    fun tryInstall(hwnd: Long): Boolean {
        if (!available) return false
        if (hwnd == 0L) {
            log.warning("No native window frame: no window handle")
            return false
        }
        val ok = runCatching { install(hwnd) != 0 }.getOrElse {
            log.warning("Native window frame failed: $it")
            false
        }
        if (ok) log.info("Native window frame on") else log.warning("Native window frame could not be installed")
        return ok
    }
}
