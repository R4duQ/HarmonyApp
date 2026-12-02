package com.harmony.desktop.connect

import com.harmony.core.remote.ConnectClient
import com.harmony.core.remote.LinkAction
import com.harmony.core.remote.PhoneLinkClient
import com.harmony.core.remote.PhoneLinks
import com.harmony.core.remote.PhoneNowPlaying
import com.harmony.core.remote.RemoteRepeat
import com.harmony.core.remote.RemoteTrack
import com.harmony.core.remote.queue.MediaRef
import com.harmony.core.remote.queue.Origin
import com.harmony.core.remote.queue.QueueEntry
import com.harmony.core.remote.queue.QueueOp
import com.harmony.core.remote.queue.QueueState
import com.harmony.desktop.engine.AudioEngine
import com.harmony.desktop.engine.CountingSink
import com.harmony.desktop.engine.DecodeStream
import com.harmony.desktop.engine.Decoder
import com.harmony.desktop.player.Art
import com.harmony.desktop.player.Deck
import com.harmony.desktop.player.PlayerController
import com.harmony.desktop.player.Repeat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * The phone link on the computer, end to end on real sockets: a phone that
 * plays itself shows in the player bar and Now Playing (the deck), the
 * buttons there reach it, and the shared queue that follows it can be
 * edited from here.
 */
class PhoneLinkDeskTest {
    private class SilentDecoder : Decoder {
        override fun open(source: String, startMs: Long, sampleRate: Int, channels: Int) = object : DecodeStream {
            override val input = java.io.ByteArrayInputStream(ByteArray(sampleRate * channels * 2 * 30))
            override fun finish(): String? = null
            override fun close() {}
        }
    }

    private val engine = AudioEngine({ CountingSink() }, SilentDecoder())
    private val player = PlayerController(engine, pcId = "pc-1")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val remote = PhoneRemote()
    private val links = PhoneLinks(onChange = remote::changed).also { remote.links = it }
    private val deck = Deck(player, remote, scope)
    private val closers = mutableListOf<AutoCloseable>()

    @After fun tearDown() {
        closers.asReversed().forEach { runCatching { it.close() } }
        scope.cancel()
        engine.stop()
    }

    private val playing = AtomicReference(np("sdp interlude", playing = true))
    private val done = CopyOnWriteArrayList<LinkAction>()

    private fun np(title: String, playing: Boolean, at: Long = 41_000) = PhoneNowPlaying(
        "Pixel 8", RemoteTrack("7", title, "Travis Scott", "Birds", 191_000, url = "", artUrl = "http://192.0.2.5/art/7", key = "dev:phone:7"),
        at, 191_000, playing, shuffle = false, repeat = RemoteRepeat.OFF,
    )

    private fun waitFor(what: String, ms: Long = 5_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    /** The computer's Connect host with the link, and a phone linked to it. */
    private fun linkPhone(): PhoneLinkClient {
        val host = ConnectHost(
            pcId = "pc-1", pcName = { "PC" }, renderer = player,
            initialPhones = mapOf("tok" to "Pixel 8"), savePhones = {},
            httpPort = 0, discoveryPort = 0, links = links,
        ).also { it.start(); closers += it }
        val port = host.state.value.port
        return PhoneLinkClient(
            ConnectClient("127.0.0.1", port, "tok", timeoutMs = 1_000),
            snapshot = { playing.get() },
            onCommand = { c ->
                done += c.action
                // The phone does it and says so.
                val now = playing.get()
                when (c.action) {
                    LinkAction.PAUSE -> playing.set(now.copy(playing = false))
                    LinkAction.PLAY -> playing.set(now.copy(playing = true))
                    LinkAction.NEXT -> playing.set(np("$$$ (feat. Normani)", playing = true, at = 0))
                    LinkAction.SEEK -> playing.set(now.copy(positionMs = c.positionMs ?: 0))
                    LinkAction.REPEAT -> playing.set(now.copy(repeat = RemoteRepeat.ALL))
                    else -> Unit
                }
                (closers.last() as PhoneLinkClient).poke()
            },
            waitMs = 1_000,
        ).start().also { closers += it }
    }

    @Test fun thePhoneShowsInThePlayerWhileTheComputerHasNothingOfItsOwn() {
        linkPhone()
        waitFor("shown") { deck.nowPlaying.value?.title == "sdp interlude" }
        val shown = deck.nowPlaying.value!!
        assertEquals(Deck.Source.PHONE, deck.source.value)
        assertTrue(shown.onPhone)
        assertEquals("Pixel 8", shown.fromPhone)
        assertEquals(Art.Url("http://192.0.2.5/art/7"), shown.art)
        assertTrue(deck.playing.value)
        assertTrue("the position runs on from what the phone said", deck.positionMs() in 41_000..45_000)
    }

    @Test fun theButtonsHereReachThePhoneAndTheScreenFollowsIt() {
        linkPhone()
        waitFor("shown") { deck.nowPlaying.value?.title == "sdp interlude" }
        Thread.sleep(200)
        deck.togglePlay()
        assertFalse("the press shows at once, before the phone answers", remote.phone.value!!.nowPlaying.playing)
        waitFor("and on the screen", 200) { !deck.playing.value }
        waitFor("paused on the phone") { done.contains(LinkAction.PAUSE) }
        deck.seek(90_000)
        waitFor("seeked on the phone") { done.contains(LinkAction.SEEK) && playing.get().positionMs == 90_000L }
        deck.cycleRepeat()
        waitFor("repeat on the phone") { playing.get().repeat == RemoteRepeat.ALL }
        waitFor("the screen shows the phone's repeat") { deck.repeat.value == Repeat.ALL }
        deck.next()
        waitFor("the next song shows") { deck.nowPlaying.value?.title == "$$$ (feat. Normani)" }
        assertEquals(listOf(LinkAction.PAUSE, LinkAction.SEEK, LinkAction.REPEAT, LinkAction.NEXT), done.toList())
    }

    @Test fun musicStartedHereTakesTheScreenBackAndThePhoneKeepsPlaying() {
        linkPhone()
        waitFor("shown") { deck.source.value == Deck.Source.PHONE }
        player.play(com.harmony.core.remote.PlayRequest(RemoteTrack("x", "Local", "Me", "Mine", 60_000, "http://192.0.2.1/x"), 0, playing = true, phoneName = "Other"))
        waitFor("the computer's own") { deck.source.value == Deck.Source.COMPUTER }
        assertFalse("nothing was sent to the phone", done.isNotEmpty())
    }

    @Test fun theSharedQueueFollowingThePhoneShowsAndCanBeEditedHere() {
        val ops = CopyOnWriteArrayList<QueueOp>()
        player.onSharedEdit = { ops += it }
        linkPhone()
        waitFor("shown") { deck.nowPlaying.value?.title == "sdp interlude" }
        fun entry(id: String, origin: Origin, priority: Boolean = false) =
            QueueEntry("e$id", MediaRef("dev:phone:$id", "phone", id, "Song $id", "Artist"), origin, priority = priority)
        player.sharedQueue(
            QueueState(
                entries = listOf(entry("7", Origin.LIST), entry("8", Origin.MANUAL, priority = true), entry("9", Origin.LIST)),
                currentId = "e7", owner = "phone",
            ),
        )
        waitFor("up next from the shared queue") { deck.nowPlaying.value?.upNext?.map { it.title } == listOf("Song 8", "Song 9") }
        assertEquals("Next up", deck.nowPlaying.value!!.upNext[0].label)
        player.sharedRemove("e9")
        assertEquals(listOf(QueueOp.Remove(listOf("e9"))), ops.toList())
    }

    /** The phone's library on the computer: fetched when offered, again only when its version changes, played on the phone. */
    @Test fun thePhonesLibraryShowsHereAndPlaysOnThePhone() {
        val fetches = java.util.concurrent.atomic.AtomicInteger()
        var lib = com.harmony.core.remote.PhoneLibrary("v1", List(500) { i ->
            com.harmony.core.remote.LibrarySong(i.toLong(), "Song $i", "Artist ${i % 9}", "Album ${i % 30}", null, (i % 30).toLong(), 200_000, i % 12 + 1, 1, 2020, i % 2 == 0, "FLAC 16/44.1")
        })
        val files = com.harmony.core.remote.MiniHttpServer(0, "phone-files") { req ->
            if (req.path == "/library" && req.query["t"] == "s") { fetches.incrementAndGet(); com.harmony.core.remote.HttpResponse.json(lib.toJson()) }
            else com.harmony.core.remote.HttpResponse.text(404, "no")
        }.start().also { closers += it }
        fun offer(v: String) = com.harmony.core.remote.LibraryOffer(v, "http://127.0.0.1:${files.boundPort}/library?t=s", "http://127.0.0.1:${files.boundPort}/libart/{id}?t=s")
        playing.set(playing.get().copy(library = offer("v1")))
        val link = linkPhone()
        waitFor("the library arrived") { remote.library.value?.library?.songs?.size == 500 }
        val shown = remote.library.value!!
        assertEquals("Pixel 8", shown.phoneName)
        assertTrue(shown.linked)
        assertEquals("http://127.0.0.1:${files.boundPort}/libart/4?t=s", shown.artUrl(shown.library.songs[4]))
        assertEquals("no cover offered for a song without one", null, shown.artUrl(shown.library.songs[3]))

        // Heartbeats with the same version: nothing fetched again.
        repeat(3) { link.poke(); Thread.sleep(100) }
        assertEquals(1, fetches.get())

        // Played from here: the phone gets the songs and where to start.
        val got = CopyOnWriteArrayList<com.harmony.core.remote.LinkCommand>()
        Thread.sleep(150)
        assertTrue(remote.playSongs(listOf(10, 11, 12), 1))
        assertTrue(remote.playNext(listOf(40)))
        waitFor("done on the phone") { done.containsAll(listOf(LinkAction.PLAY_SONGS, LinkAction.PLAY_NEXT)) }

        // A song added on the phone: a new version, fetched once.
        lib = lib.copy(version = "v2", songs = lib.songs + lib.songs[0].copy(id = 999, title = "New"))
        playing.set(playing.get().copy(library = offer("v2")))
        link.poke()
        waitFor("the new library") { remote.library.value?.library?.version == "v2" }
        assertEquals(2, fetches.get())
        assertEquals(501, remote.library.value!!.library.songs.size)

        // The phone goes: the library stays, marked as not linked, its covers gone.
        link.close()
        waitFor("let go") { remote.library.value?.linked == false }
        assertEquals(501, remote.library.value!!.library.songs.size)
        assertEquals(null, remote.library.value!!.offer)
        assertFalse("nothing plays while it's away", remote.playSongs(listOf(1), 0))
    }
}
