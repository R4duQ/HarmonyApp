package com.harmony.desktop.player

import com.harmony.core.remote.ControlAction
import com.harmony.core.remote.ControlRequest
import com.harmony.core.remote.PhoneLink
import com.harmony.core.remote.PlayRequest
import com.harmony.core.remote.RemoteState
import com.harmony.core.remote.RemoteTrack
import com.harmony.desktop.connect.ZeroInput
import com.harmony.desktop.engine.AudioEngine
import com.harmony.desktop.engine.CountingSink
import com.harmony.desktop.engine.DecodeStream
import com.harmony.desktop.engine.Decoder
import com.harmony.desktop.engine.EngineStatus
import com.harmony.desktop.engine.PcmSink
import com.harmony.desktop.library.LocalTrack
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections

/** The queue's order, and playing on when songs, phones and sound cards let go. */
class PlayerStabilityTest {
    /** Each song a minute of silence, unless it is [gone]; one in [cutAfterMs] breaks off that far into the read. */
    private class Songs : Decoder {
        val opened: MutableList<Pair<String, Long>> = Collections.synchronizedList(mutableListOf())
        val gone: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
        @Volatile var cutAfterMs: Long? = null
        override fun open(source: String, startMs: Long, sampleRate: Int, channels: Int): DecodeStream {
            opened += source to startMs
            if (source in gone) throw IOException("$source is gone")
            val cut = cutAfterMs
            return object : DecodeStream {
                override val input = ZeroInput(sampleRate * channels * 4L * (cut ?: 60_000) / 1000)
                override fun finish(): String? = if (cut != null) "connection reset" else null
                override fun close() {}
            }
        }
    }

    private val songs = Songs()
    private val engine = AudioEngine({ CountingSink(realTime = true) }, songs)
    private val player = PlayerController(engine)

    @After fun tearDown() = engine.shutdown()

    private fun tracks(n: Int) = List(n) { LocalTrack("/m/$it.flac", "Song $it", "Artist", "Album", durationMs = 60_000) }

    private fun waitFor(what: String, limitMs: Long = 10_000, done: () -> Boolean) {
        val end = System.nanoTime() + limitMs * 1_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "no $what: ${engine.state.value}, at ${engine.positionMs()}, opened ${songs.opened}" }
            Thread.sleep(5)
        }
    }

    private fun shown() = player.nowPlaying.value!!.upNext.map { it.queueIndex!! }

    // ---- The queue ------------------------------------------------------------------

    @Test fun `the queue shows every song, not the first thirty`() {
        player.playLocal(tracks(500), 0)
        assertEquals((1..499).toList(), shown())
    }

    @Test fun `a song moved while shuffled plays where it was put, and the queue stays as it was`() {
        player.playLocal(tracks(12), 0)
        player.toggleShuffle()
        val before = shown()
        // The last one shown, first.
        player.moveInQueue(before.last(), before.first())
        val moved = listOf(before.last()) + before.dropLast(1)
        assertEquals(moved, shown())
        assertEquals(tracks(12), player.queue.value)
        for (i in moved) {
            player.next()
            assertEquals(i, player.index.value)
        }
    }

    @Test fun `every song can be moved anywhere, played before or not, in every mode`() {
        for (shuffle in listOf(false, true)) for (repeat in Repeat.entries) for (from in 0..6) for (to in 0..6) {
            player.playLocal(tracks(8), 3)
            if (player.shuffle.value != shuffle) player.toggleShuffle()
            while (player.repeat.value != repeat) player.cycleRepeat()
            val current = player.nowPlaying.value!!.key
            val before = player.nowPlaying.value!!.upNext
            val a = before.getOrNull(from) ?: continue
            val b = before.getOrNull(to) ?: continue
            player.moveInQueue(a.queueIndex!!, b.queueIndex!!)
            val expected = before.map { it.title }.toMutableList().apply { add(to, removeAt(from)) }
            val where = "shuffle=$shuffle repeat=$repeat $from -> $to"
            assertEquals(where, expected, player.nowPlaying.value!!.upNext.map { it.title })
            assertEquals(where, current, player.nowPlaying.value!!.key)
            assertEquals(where, current, player.queue.value[player.index.value].path)
            assertEquals(where, 8, player.queue.value.toSet().size)
        }
    }

    @Test fun `a gapless step that comes after another song was picked changes nothing`() {
        player.playLocal(tracks(10), 0)
        val step = engine.upcoming()!!
        player.playQueueItem(6)
        engine.onAdvanced(step)
        assertEquals(6, player.index.value)
        assertEquals("/m/6.flac", player.nowPlaying.value?.key)
    }

    // ---- Songs that won't play -------------------------------------------------------

    @Test fun `a song that won't play is passed over`() {
        songs.gone += listOf("/m/1.flac", "/m/2.flac")
        player.playLocal(tracks(5), 1)
        waitFor("the next playable song") { player.index.value == 3 && engine.state.value.status == EngineStatus.PLAYING }
    }

    @Test fun `with nothing playable the queue stops and says why`() {
        val all = tracks(40)
        songs.gone += all.map { it.path }
        player.playLocal(all, 0)
        waitFor("the end of the tries") { songs.opened.size >= 10 && engine.state.value.status == EngineStatus.ERROR }
        Thread.sleep(300)
        assertEquals(10, songs.opened.size)
        assertEquals(EngineStatus.ERROR, engine.state.value.status)
        // The file is back (its drive plugged in again): play tries it once more.
        songs.gone.clear()
        player.togglePlay()
        waitFor("music") { engine.state.value.status == EngineStatus.PLAYING }
    }

    // ---- The sound card --------------------------------------------------------------

    /** A sound card that stops for good after [aliveMs]: takes no more, plays no more, says nothing. */
    private class DyingSink(aliveMs: Long, private val real: CountingSink = CountingSink(realTime = true)) : PcmSink by real {
        private val end = System.nanoTime() + aliveMs * 1_000_000
        private var last = 0L
        private val dead get() = System.nanoTime() > end
        override fun available() = if (dead) 0 else real.available()
        override fun framesPlayed(): Long { if (!dead) last = real.framesPlayed(); return last }
    }

    @Test fun `a lost sound card is opened again, and the song goes on from there`() {
        val made = Collections.synchronizedList(mutableListOf<PcmSink>())
        val e = AudioEngine({ (if (made.isEmpty()) DyingSink(700) else CountingSink(realTime = true)).also { made += it } }, songs)
        val p = PlayerController(e)
        try {
            p.playLocal(tracks(5), 2)
            waitFor("a second output") { made.size == 2 }
            waitFor("the song going on") { e.state.value.status == EngineStatus.PLAYING && e.positionMs() > 900 }
            assertEquals("the same song", 2, p.index.value)
            assertTrue("from where it was, not the start: ${songs.opened}", songs.opened.last().second in 300..900)
        } finally { e.shutdown() }
    }

    @Test fun `no sound card at all is said, not skipped through the queue`() {
        val e = AudioEngine({ DyingSink(0) }, songs)
        val p = PlayerController(e)
        try {
            p.playLocal(tracks(5), 0)
            waitFor("the error") { e.state.value.status == EngineStatus.ERROR }
            assertTrue(e.state.value.error.orEmpty(), e.state.value.error.orEmpty().startsWith("No sound output"))
            Thread.sleep(200)
            assertEquals(0, p.index.value)
        } finally { e.shutdown() }
    }

    @Test fun `a long pause isn't taken for a lost sound card`() {
        player.playLocal(tracks(2), 0)
        waitFor("music") { engine.positionMs() > 100 }
        engine.pause()
        Thread.sleep(3_500)
        assertEquals(EngineStatus.PAUSED, engine.state.value.status)
        assertEquals(1, songs.opened.size)
    }

    // ---- The phone's music -----------------------------------------------------------

    private fun remote(id: String) = RemoteTrack(id, "Song $id", "Artist", "Album", 60_000, "http://phone/$id")
    private fun play(id: String, at: Long = 0, playing: Boolean = true, next: List<RemoteTrack> = emptyList(), followUp: Boolean = false) =
        PlayRequest(remote(id), at, playing, "Pixel 8", next, autoAdvance = next.isNotEmpty(), followUp = followUp)

    private val away = PhoneLink.Reconnecting("Pixel 8", 1)
    private val back = PhoneLink.Connected("Pixel 8", 1)

    /** Plays the phone's song until it breaks off with the phone out of reach. */
    private fun breakOff() {
        player.linkChanged(back)
        songs.cutAfterMs = 1_000
        player.play(play("a"))
        waitFor("the song heard") { engine.positionMs() > 600 }
        player.linkChanged(away)
        songs.gone += "http://phone/a"
        waitFor("the break") { engine.state.value.status == EngineStatus.ERROR }
        Thread.sleep(50)
    }

    private fun phoneBack() {
        songs.cutAfterMs = null
        songs.gone.clear()
        player.linkChanged(back)
    }

    @Test fun `a phone song that broke off waits for the phone, however long, and goes on where it stopped`() {
        breakOff()
        assertEquals("not an error to the phone, which would skip the song", RemoteState.LOADING, player.status().state)
        val tries = songs.opened.size
        Thread.sleep(6_000)
        assertEquals("nothing to try while the phone is away", tries, songs.opened.size)
        phoneBack()
        waitFor("the song again") { engine.state.value.status == EngineStatus.PLAYING }
        assertTrue("where it stopped: ${songs.opened}", songs.opened.last().second in 500..1_100)
        assertEquals(RemoteState.PLAYING, player.status().state)
    }

    @Test fun `paused while the phone was away, it comes back paused`() {
        breakOff()
        player.control(ControlRequest(ControlAction.PAUSE))
        assertEquals(RemoteState.PAUSED, player.status().state)
        phoneBack()
        waitFor("the song again") { engine.state.value.status == EngineStatus.PAUSED }
    }

    @Test fun `a phone song that fails at its start is an error at once`() {
        player.linkChanged(back)
        songs.gone += "http://phone/a"
        player.play(play("a"))
        waitFor("the error") { player.status().state == RemoteState.ERROR }
        player.linkChanged(away)
    }

    @Test fun `up next keeps the songs the phone sent after a gapless step`() {
        player.linkChanged(back)
        player.play(play("a", next = listOf(remote("b"), remote("c"), remote("d"))))
        waitFor("music") { engine.state.value.status == EngineStatus.PLAYING }
        val step = engine.upcoming()!!
        // The phone's new list, with "b" gone from its head already.
        player.play(play("a", next = listOf(remote("c"), remote("d")), followUp = true))
        engine.load(step.source, 0, true, 60_000)
        engine.onAdvanced(step)
        assertEquals(listOf("Song c", "Song d"), player.nowPlaying.value!!.upNext.map { it.title })
    }

    @Test fun `this computer's song waits where it was while a phone plays here`() {
        player.playLocal(tracks(3), 1)
        player.seek(20_000)
        waitFor("music") { engine.state.value.status == EngineStatus.PLAYING && engine.positionMs() > 20_000 }
        player.play(play("a", at = 5_000))
        waitFor("the phone's song") { engine.state.value.source == "http://phone/a" }
        player.disconnect("Pixel 8")
        assertEquals("/m/1.flac", player.nowPlaying.value?.key)
        player.togglePlay()
        waitFor("the computer's song") { engine.state.value.source == "/m/1.flac" && songs.opened.last().first == "/m/1.flac" }
        assertTrue("from the start again: ${songs.opened.last()}", songs.opened.last().second >= 20_000)
        assertNotEquals(0L, engine.positionMs())
    }

    @Test fun `the phone is told the volume as set, not the muted sound`() {
        player.setVolumeOf = { 0.7f }
        player.setOutputVolume(0f)
        assertEquals(0.7f, player.status().volume, 0.001f)
        player.play(play("a"))
        assertEquals(0.7f, player.status().volume, 0.001f)
    }
}
