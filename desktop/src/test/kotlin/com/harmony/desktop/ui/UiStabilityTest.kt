package com.harmony.desktop.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.harmony.desktop.AppStoreForTests
import com.harmony.desktop.DesktopApp
import com.harmony.desktop.engine.EngineStatus
import com.harmony.desktop.library.CoverCache
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.Art
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/** The screens as they are used: dragged, resized, typed in, gone back to, with a big library. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class UiStabilityTest {
    private val apps = mutableListOf<DesktopApp>()

    @After fun tearDown() = apps.forEach { it.close() }

    private fun app(songs: Int = 40, tracks: List<LocalTrack> = AppStoreForTests.tracks(songs)) = AppStoreForTests.app(tracks).also { apps += it }

    private fun ComposeUiTest.show(app: DesktopApp) {
        mainClock.autoAdvance = false
        setContent { HarmonyDesktopApp(app) }
        settle(800)
    }

    private fun ComposeUiTest.settle(ms: Long = 900) {
        repeat((ms / 100).toInt()) { mainClock.advanceTimeBy(100); waitForIdle() }
    }

    private fun ComposeUiTest.click(tag: String) {
        onAllNodesWithTag(tag)[0].performMouseInput { click() }
        settle()
    }

    /** Lets real time pass too: what loads in the background needs it. */
    private fun ComposeUiTest.waitReal(what: String, limitMs: Long = 15_000, done: () -> Boolean) {
        val end = System.nanoTime() + limitMs * 1_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "no $what" }
            Thread.sleep(20)
            Snapshot.sendApplyNotifications()
            mainClock.advanceTimeBy(100)
            waitForIdle()
        }
    }

    private fun DesktopApp.titles() = player.nowPlaying.value!!.upNext.map { it.title }

    // ---- The queue ------------------------------------------------------------------

    @Test fun `a row dragged by its handle stays whole, shows where it lands, and lands there`() = runDesktopComposeUiTest(1280, 820) {
        val app = app()
        app.play(AppStoreForTests.tracks(40))
        show(app)
        click("np_queue")
        val before = app.titles()
        val list = onNodeWithTag("queue_list")
        val top = list.getBoundsInRoot().top
        fun middle(i: Int) = onNodeWithTag("queue_row_$i").getBoundsInRoot().let { ((it.top + it.bottom) / 2 - top) }
        val from = middle(4)
        val to = middle(1)
        list.performMouseInput { moveTo(Offset(20.dp.toPx(), from.toPx())); press(); moveTo(Offset(20.dp.toPx(), (from - 30.dp).toPx())); moveTo(Offset(20.dp.toPx(), to.toPx())) }
        settle(200)
        // The copy under the pointer is a whole row, over the list, not cut by the row's own box.
        val held = onNodeWithTag("queue_dragged").assertIsDisplayed().getBoundsInRoot()
        assertEquals(52f, (held.bottom - held.top).value, 0.5f)
        assertEquals((to - 26.dp + top).value, held.top.value, 3f)
        onNodeWithTag("queue_drop").assertIsDisplayed()
        assertEquals("nothing moves until it is let go", before, app.titles())
        list.performMouseInput { release() }
        settle(300)
        assertEquals(before.toMutableList().apply { add(1, removeAt(4)) }, app.titles())
        assertEquals(0, onAllNodesWithTag("queue_dragged").fetchSemanticsNodes().size)
        assertEquals("a drag isn't a click", 0, app.player.index.value)
    }

    @Test fun `held at the edge, the list turns, and a song goes further than the screen shows`() = runDesktopComposeUiTest(1280, 820) {
        val app = app(80)
        app.play(AppStoreForTests.tracks(80))
        show(app)
        click("np_queue")
        val moved = app.titles()[0]
        val list = onNodeWithTag("queue_list")
        val bounds = list.getBoundsInRoot()
        val from = onNodeWithTag("queue_row_0").getBoundsInRoot().let { (it.top + it.bottom) / 2 - bounds.top }
        list.performMouseInput { moveTo(Offset(20.dp.toPx(), from.toPx())); press(); moveTo(Offset(20.dp.toPx(), (from + 40.dp).toPx())); moveTo(Offset(20.dp.toPx(), (bounds.bottom - bounds.top - 6.dp).toPx())) }
        settle(1_500)
        list.performMouseInput { release() }
        settle(300)
        assertTrue("landed at ${app.titles().indexOf(moved)}", app.titles().indexOf(moved) > 15)
    }

    // ---- The window's size ----------------------------------------------------------

    @Test fun `every button of the player stays inside the smallest window`() {
        for ((w, h) in listOf(960 to 640, 1100 to 700)) runDesktopComposeUiTest(w, h) {
            val app = app()
            app.play(AppStoreForTests.tracks(40))
            show(app)
            for (tag in listOf("bar_shuffle", "bar_previous", "bar_play", "bar_next", "bar_repeat", "bar_signal", "np_queue", "bar_more")) whole(tag, w, 24f)
            whole("bar_song", w, 90f)
            // On the cover: the artist's name in the middle leads to their page.
            onAllNodesWithTag("bar_song")[0].performMouseInput { click(Offset(20.dp.toPx(), height / 2f)) }
            settle()
            for (tag in listOf("np_shuffle", "np_previous", "np_play", "np_next", "np_radio", "np_volume", "np_connect")) whole(tag, w, 24f)
            whole("np_progress", w, 200f)
        }
    }

    private fun ComposeUiTest.whole(tag: String, window: Int, atLeast: Float) {
        // Unmerged: Now Playing takes every click, so what isn't a button counts as part of it.
        val b = onAllNodesWithTag(tag, useUnmergedTree = true)[0].getBoundsInRoot()
        assertTrue("$tag at $window: $b", b.left.value >= 0 && b.right.value <= window && (b.right - b.left).value >= atLeast)
    }

    @Test fun `the table drops columns before its titles become unreadable`() {
        val all = setOf("Format", "Plays", "Added", "Sample rate", "Tags")
        assertEquals(all, fittingColumns(all, 1_400.dp))
        assertEquals(emptySet<String>(), fittingColumns(all, 600.dp))
        assertEquals("the most useful one stays longest", setOf("Format"), fittingColumns(all, 700.dp))
        assertEquals("only what was chosen", setOf("Added"), fittingColumns(setOf("Added"), 1_400.dp))
    }

    @Test fun `titles in Tracks stay readable in the smallest window`() {
        for ((w, all) in listOf(960 to false, 1280 to true)) runDesktopComposeUiTest(w, 640) {
            show(app())
            click("nav_songs")
            fun left(header: String) = onAllNodesWithText(header)[0].getBoundsInRoot().left.value
            assertTrue("titles at $w: ${left("ARTIST") - left("TITLE")}", left("ARTIST") - left("TITLE") >= 150)
            assertEquals("Added at $w", if (all) 1 else 0, onAllNodesWithText("ADDED").fetchSemanticsNodes().size)
        }
    }

    // ---- Back -----------------------------------------------------------------------

    @Test fun `going back finds the page as it was left, going there anew starts fresh`() = runDesktopComposeUiTest(1280, 820) {
        show(app(200))
        click("nav_songs")
        onNodeWithTag("tracks_filter").performTextInput("Song")
        settle()
        onNodeWithTag("tracks_page").performScrollToIndex(120)
        settle()
        val seen = onAllNodesWithTag("select_119").fetchSemanticsNodes().size
        assertEquals(1, seen)
        click("nav_albums")
        assertEquals(0, onAllNodesWithTag("tracks_page").fetchSemanticsNodes().size)
        click("title_back")
        assertEquals("the scroll", 1, onAllNodesWithTag("select_119").fetchSemanticsNodes().size)
        onNodeWithTag("tracks_page").performScrollToIndex(0)
        settle()
        onNodeWithTag("tracks_filter").assertTextContains("Song")
        click("nav_albums")
        click("nav_songs")
        assertEquals("a filter left on would hide songs", 0, onAllNodesWithText("Song", substring = false).fetchSemanticsNodes().size)
    }

    // ---- The keyboard ---------------------------------------------------------------

    private fun key(k: Key, type: KeyEventType = KeyEventType.KeyDown, ctrl: Boolean = false) = KeyEvent(k, type, isCtrlPressed = ctrl).let { Shortcuts.handler!!(it) || Shortcuts.fallback!!(it) }
    private fun tap(k: Key, ctrl: Boolean = false) { key(k, ctrl = ctrl); key(k, KeyEventType.KeyUp, ctrl) }

    @Test fun `the keyboard plays, seeks, skips and turns the volume`() = runDesktopComposeUiTest(1280, 820) {
        val app = app()
        app.play(AppStoreForTests.tracks(40))
        show(app)
        waitReal("music") { app.engine.state.value.status == EngineStatus.PLAYING }
        tap(Key.Spacebar)
        assertEquals(EngineStatus.PAUSED, app.engine.state.value.status)
        // Held down it repeats: still one press.
        repeat(5) { key(Key.Spacebar) }
        key(Key.Spacebar, KeyEventType.KeyUp)
        assertNotEquals(EngineStatus.PAUSED, app.engine.state.value.status)
        app.deck.seek(30_000)
        tap(Key.DirectionRight)
        assertTrue("${app.deck.positionMs()}", app.deck.positionMs() in 35_000..36_500)
        tap(Key.DirectionLeft)
        assertTrue("${app.deck.positionMs()}", app.deck.positionMs() in 30_000..32_500)
        app.setVolume(0.5f)
        tap(Key.DirectionUp, ctrl = true)
        assertEquals(0.55f, app.settings.current.volume, 0.001f)
        tap(Key.DirectionDown, ctrl = true)
        assertEquals(0.5f, app.settings.current.volume, 0.001f)
        tap(Key.DirectionRight, ctrl = true)
        assertEquals(1, app.player.index.value)
    }

    @Test fun `slash and Ctrl+F go to the filter, and typing there never plays or seeks`() = runDesktopComposeUiTest(1280, 820) {
        val app = app()
        app.play(AppStoreForTests.tracks(40))
        show(app)
        click("nav_songs")
        onNodeWithTag("tracks_filter").assertIsNotFocused()
        key(Key.Slash)
        // Not before it is let go, or the "/" would be typed into it.
        onNodeWithTag("tracks_filter").assertIsNotFocused()
        key(Key.Slash, KeyEventType.KeyUp)
        settle(200)
        onNodeWithTag("tracks_filter").assertIsFocused()
        val status = app.engine.state.value.status
        for (k in listOf(Key.Spacebar, Key.DirectionLeft, Key.DirectionRight, Key.Slash)) assertFalse("$k is the field's", key(k))
        assertEquals(status, app.engine.state.value.status)
        // Gone from the page, the field no longer keeps the keys.
        click("nav_connect")
        assertTrue(key(Key.Spacebar))
        key(Key.Spacebar, KeyEventType.KeyUp)
        // A page without a filter: the search page.
        key(Key.F, ctrl = true)
        settle()
        onNodeWithTag("search").assertIsDisplayed()
    }

    @Test fun `a button clicked with the mouse doesn't take the space bar from play`() = runDesktopComposeUiTest(1280, 820) {
        val app = app()
        app.play(AppStoreForTests.tracks(40))
        show(app)
        click("bar_next")
        onAllNodesWithTag("bar_next")[0].assertIsFocused()
        waitReal("music") { app.engine.state.value.status == EngineStatus.PLAYING }
        // As the window does it: before the focused button sees the key.
        assertTrue(Shortcuts.handler!!(KeyEvent(Key.Spacebar, KeyEventType.KeyDown)))
        assertEquals(EngineStatus.PAUSED, app.engine.state.value.status)
        assertEquals(1, app.player.index.value)
    }

    // ---- Covers ---------------------------------------------------------------------

    private fun png(rgb: Int) = ByteArrayOutputStream().also { out ->
        ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB).apply { for (x in 0..7) for (y in 0..7) setRGB(x, y, rgb) }, "png", out)
    }.toByteArray()

    private val Red = 0xFF0000
    private val Blue = 0x0000FF

    /** Draws [content] on the screen's own thread, effects included, as the app does (the test rule goes on from a load on the loading thread). */
    private inner class Screen(content: @Composable () -> Unit) : AutoCloseable {
        private val start = System.nanoTime()
        private fun <T> onScreen(block: () -> T): T {
            var out: Result<T>? = null
            SwingUtilities.invokeAndWait { out = runCatching(block) }
            return out!!.getOrThrow()
        }
        private val scene = onScreen { ImageComposeScene(100, 100, coroutineContext = Dispatchers.Main, content = content) }
        fun set(change: () -> Unit) = onScreen(change)
        fun colour(): Int = onScreen {
            val c = scene.render(System.nanoTime() - start).toComposeImageBitmap().toPixelMap()[50, 25]
            ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()
        }
        fun waitFor(what: String, colour: Int) {
            val end = System.nanoTime() + 15_000_000_000
            while (colour() != colour) { check(System.nanoTime() < end) { "no $what" }; Thread.sleep(20) }
        }
        override fun close() = onScreen { scene.close() }
    }

    @Test fun `a new song never keeps the old one's cover, and gets its own once the phone is back`() {
        val phoneThere = AtomicBoolean(false)
        val asked = AtomicInteger()
        val loader = ImageLoader(CoverCache(createTempDir("covers"))) { url ->
            if (url == "a") png(Red) else { asked.incrementAndGet(); if (phoneThere.get()) png(Blue) else null }
        }
        var art by mutableStateOf<Art>(Art.Url("a"))
        Screen { ArtImage(art, loader, RoundedCornerShape(0.dp), Modifier.size(100.dp)) }.use { screen ->
            screen.waitFor("first cover", Red)
            screen.set { art = Art.Url("b") }
            repeat(30) { screen.colour(); Thread.sleep(20) }
            assertNotEquals("the old song's cover under the new song's name", Red, screen.colour())
            phoneThere.set(true)
            screen.waitFor("new cover", Blue)
        }
        assertTrue("asked ${asked.get()} times", asked.get() in 2..4)
    }

    @Test fun `scrolled away and back, a cover is there at once and isn't fetched again`() {
        val asked = AtomicInteger()
        val loader = ImageLoader(CoverCache(createTempDir("covers"))) { asked.incrementAndGet(); png(Red) }
        var on by mutableStateOf(true)
        Screen { if (on) ArtImage(Art.Url("a"), loader, RoundedCornerShape(0.dp), Modifier.size(100.dp)) }.use { screen ->
            screen.waitFor("cover", Red)
            repeat(5) {
                screen.set { on = false }
                assertNotEquals(Red, screen.colour())
                screen.set { on = true }
                assertEquals("drawn on its first frame", Red, screen.colour())
            }
        }
        assertEquals(1, asked.get())
    }

    // ---- A big library, and work left on the screen's own thread ----------------------

    @Test fun `the library is grouped away from the screen's thread when it changes`() = runDesktopComposeUiTest(200, 200) {
        val readBy = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        class Watched(private val of: List<LocalTrack>) : AbstractList<LocalTrack>() {
            override val size get() = of.size
            override fun get(index: Int) = of[index].also { readBy += Thread.currentThread().name }
            override fun equals(other: Any?) = this === other
            override fun hashCode() = System.identityHashCode(this)
        }
        var tracks by mutableStateOf<List<LocalTrack>>(emptyList())
        val none = emptyMap<String, com.harmony.desktop.PlayStat>()
        lateinit var index: State<LibraryIndex>
        setContent { index = rememberIndex(tracks, none) }
        tracks = Watched(AppStoreForTests.tracks(500))
        waitReal("the new index") { index.value.tracks.size == 500 }
        assertTrue("$readBy", readBy.isNotEmpty() && readBy.none { "AWT" in it || "Test worker" in it || it == "main" })
    }

    @Test fun `ten thousand songs open, scroll and filter without a stall`() = runDesktopComposeUiTest(1280, 820) {
        val app = app(10_000)
        show(app)
        fun timed(what: String, limitMs: Long, block: () -> Unit) {
            val t = System.nanoTime()
            block()
            waitForIdle()
            val ms = (System.nanoTime() - t) / 1_000_000
            assertTrue("$what took $ms ms", ms < limitMs)
        }
        timed("opening Tracks", 6_000) { click("nav_songs") }
        timed("jumping to the end", 3_000) { onNodeWithTag("tracks_page").performScrollToIndex(9_900); mainClock.advanceTimeByFrame() }
        onNodeWithTag("tracks_page").performScrollToIndex(0)
        settle(200)
        timed("a letter in the filter", 1_500) { onNodeWithTag("tracks_filter").performTextInput("9"); mainClock.advanceTimeByFrame() }
        assertTrue("only what's on screen is built", onAllNodesWithTag("tracks_page")[0].fetchSemanticsNode().children.size < 60)
    }

    @Test fun `the queue's header and the lyrics aren't redrawn with every step of the clock`() = runDesktopComposeUiTest(800, 600) {
        val app = app()
        app.play(AppStoreForTests.tracks(40))
        waitReal("music") { app.engine.state.value.status == EngineStatus.PLAYING }
        mainClock.autoAdvance = false
        val lines = List<Pair<Long?, String>>(30) { it * 60_000L to "Line $it" }
        val np = app.player.nowPlaying.value
        val queue = AppStoreForTests.tracks(40)
        setContent {
            HarmonyTheme(dark = true) {
                CompositionLocalProvider(LocalNav provides Nav {}) {
                    androidx.compose.foundation.layout.Column {
                        QueueHeader(app, np, true, queue, queue.withIndex().map { it.index to it.value }, 60_000L * 39, null, {}, PlayerFx())
                        SyncedLyricsList(app, lines, true, false, Modifier)
                    }
                }
            }
        }
        settle(1_000)
        val before = Recomposer.runningRecomposers.value.sumOf { it.changeCount }
        repeat(30) { Thread.sleep(15); mainClock.advanceTimeByFrame(); mainClock.advanceTimeByFrame(); waitForIdle() }
        val redraws = Recomposer.runningRecomposers.value.sumOf { it.changeCount } - before
        assertTrue("$redraws redraws in 30 steps", redraws <= 5)
    }

    @Test fun `an album's size on the disk is asked for in the background`() = runDesktopComposeUiTest(1280, 2000) {
        val dir = createTempDir("songs")
        val songs = List(3) { i -> java.io.File(dir, "$i.flac").apply { writeBytes(ByteArray(1_100_000)) }.let { LocalTrack(it.path, "Song $i", "Artist", "Album", trackNumber = i, durationMs = 60_000) } }
        val app = app(tracks = songs)
        mainClock.autoAdvance = false
        val loader = ImageLoader(app.covers)
        setContent {
            HarmonyTheme(dark = true) {
                CompositionLocalProvider(LocalNav provides Nav {}, LocalPlayerFx provides PlayerFx(), LocalImageLoader provides loader, LocalIndex provides LibraryIndex(songs, emptyMap())) {
                    RichAlbumPage(app, loader, "Album", "Artist", 0, onFileInfo = {})
                }
            }
        }
        waitReal("the size") { onAllNodesWithText("3 MB", substring = true).fetchSemanticsNodes().isNotEmpty() }
        dir.deleteRecursively()
    }

    // ---- Leaving nothing behind ------------------------------------------------------

    @Test fun `a page left, and the app closed, leave nothing running`() {
        fun working() = Thread.getAllStackTraces().keys.map { it.name }.filter { it.startsWith("harmony-") && !it.endsWith(".json") && it != "harmony-settings" }.sorted()
        val before = working()
        runDesktopComposeUiTest(1280, 820) {
            val app = app()
            app.play(AppStoreForTests.tracks(40))
            show(app)
            repeat(3) { click("np_queue"); click("title_back"); click("nav_songs"); click("nav_albums") }
            app.toggleMute()
            assertEquals("a phone sees the volume as set", app.settings.current.volume, app.player.status().volume, 0.001f)
            app.user.setPref("last", "kept")
            val t = System.nanoTime()
            app.close()
            assertTrue("closing took too long", System.nanoTime() - t < 5_000_000_000)
            assertFalse(app.scope.coroutineContext[kotlinx.coroutines.Job]!!.isActive)
            assertTrue(AppStoreForTests.userFile(app).readText().contains("kept"))
        }
        val end = System.nanoTime() + 5_000_000_000
        // Other tests' threads can still be ending: only what is there on top of them counts.
        fun left() = working().toMutableList().also { l -> before.forEach { l.remove(it) } }
        while (left().isNotEmpty() && System.nanoTime() < end) Thread.sleep(50)
        assertEquals(emptyList<String>(), left())
        assertEquals("the keyboard is let go", null, Shortcuts.fallback)
    }
}
