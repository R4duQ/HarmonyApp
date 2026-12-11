package com.harmony.core.remote

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * The phone link on real sockets: the phone says what it plays, the computer
 * shows it and sends presses back over a held request, and the play-on-the-
 * computer session is never touched by it.
 */
class PhoneLinkTest {
    private val closers = mutableListOf<AutoCloseable>()
    @After fun tearDown() = closers.asReversed().forEach { runCatching { it.close() } }

    private class Recorder : RemoteRenderer {
        val calls = CopyOnWriteArrayList<String>()
        override fun play(request: PlayRequest) { calls += "play" }
        override fun control(request: ControlRequest) { calls += "control" }
        override fun setVolume(volume: Float) { calls += "volume" }
        override fun status() = RemoteStatus(RemoteState.IDLE, null, 0, 0, 1f)
        override fun disconnect(phoneName: String?) { calls += "disconnect" }
    }

    private val renderer = Recorder()
    private val changes = CopyOnWriteArrayList<LinkedPhone?>()

    private fun server(links: PhoneLinks? = PhoneLinks(onChange = { changes += it })): Pair<MiniHttpServer, PhoneLinks?> {
        val receiver = ConnectReceiver({ PcInfo("pc-1", "PC", 0) }, Pairing(mapOf("tok" to "Pixel", "tok2" to "Galaxy")), renderer, links = links)
        return MiniHttpServer(0, "test-link", receiver::handle).start().also { closers += it } to links
    }

    private fun np(title: String, playing: Boolean = true, at: Long = 41_000) = PhoneNowPlaying(
        phoneName = "Pixel",
        track = RemoteTrack("7", title, "Travis Scott", "Birds", 191_000, url = "", artUrl = "http://phone/cover/7"),
        positionMs = at, durationMs = 191_000, playing = playing, shuffle = true, repeat = RemoteRepeat.ALL,
    )

    @Test fun whatThePhonePlaysShowsOnTheComputer() {
        val (s, links) = server()
        val phone = ConnectClient("127.0.0.1", s.boundPort, "tok")
        phone.linkState(np("sdp interlude"))
        val linked = links!!.linked!!
        assertEquals("Pixel", linked.phoneName)
        assertEquals("sdp interlude", linked.nowPlaying.track?.title)
        assertEquals("http://phone/cover/7", linked.nowPlaying.track?.artUrl)
        assertEquals(RemoteRepeat.ALL, linked.nowPlaying.repeat)
        assertTrue(linked.nowPlaying.shuffle)
        assertEquals("sdp interlude", changes.last()?.nowPlaying?.track?.title)
        // The play-on-the-computer side heard nothing.
        assertEquals(emptyList<String>(), renderer.calls.toList())
    }

    @Test fun aPressOnTheComputerReachesTheHeldRequestAtOnce() {
        val (s, links) = server()
        val phone = ConnectClient("127.0.0.1", s.boundPort, "tok")
        phone.linkState(np("sdp interlude"))
        val mark = phone.linkCommands(-1, 0).latest
        val pool = Executors.newSingleThreadExecutor()
        val got = pool.submit<Pair<LinkCommands, Long>> {
            val t0 = System.nanoTime()
            phone.linkCommands(mark, 4_000) to (System.nanoTime() - t0) / 1_000_000
        }
        Thread.sleep(300)
        assertTrue(links!!.send(LinkAction.NEXT))
        val (answer, took) = got.get(5, TimeUnit.SECONDS)
        pool.shutdown()
        assertEquals(listOf(LinkAction.NEXT), answer.commands.map { it.action })
        assertTrue("answered on the press, not at the end of the wait ($took ms)", took < 1_500)
        // Asked again from the new mark: nothing twice.
        assertEquals(emptyList<LinkCommand>(), phone.linkCommands(answer.latest, 0).commands)
    }

    @Test fun seekCarriesItsPositionAndPressesComeInOrder() {
        val (s, links) = server()
        val phone = ConnectClient("127.0.0.1", s.boundPort, "tok")
        phone.linkState(np("a"))
        val mark = phone.linkCommands(-1, 0).latest
        links!!.send(LinkAction.PAUSE)
        links.send(LinkAction.SEEK, 90_500)
        links.send(LinkAction.PLAY)
        val got = phone.linkCommands(mark, 1_000).commands
        assertEquals(listOf(LinkAction.PAUSE, LinkAction.SEEK, LinkAction.PLAY), got.map { it.action })
        assertEquals(90_500L, got[1].positionMs)
    }

    @Test fun nothingPressedBeforeThePhoneLinkedRuns() {
        val (s, links) = server()
        val phone = ConnectClient("127.0.0.1", s.boundPort, "tok")
        assertFalse("no phone linked: nothing to send to", links!!.send(LinkAction.NEXT))
        phone.linkState(np("a"))
        links.send(LinkAction.NEXT)
        // The phone (re)starts and asks from the beginning: only the mark, not old presses.
        val fresh = phone.linkCommands(-1, 0)
        assertEquals(emptyList<LinkCommand>(), fresh.commands)
        assertEquals(emptyList<LinkCommand>(), phone.linkCommands(fresh.latest, 0).commands)
    }

    @Test fun anOldPressIsDroppedNotRunLate() {
        val clock = AtomicLong(0)
        val links = PhoneLinks(clock = { clock.get() }, commandTtlMs = 8_000, goneAfterMs = 60_000)
        links.state("tok", np("a"))
        val mark = links.commands("tok", -1, 0).latest
        links.send(LinkAction.NEXT)
        clock.addAndGet(9_000)
        assertEquals("the phone was away longer than a press waits", emptyList<LinkCommand>(), links.commands("tok", mark, 0).commands)
    }

    @Test fun aQuietPhoneIsLetGoAndAHeldRequestKeepsItLinked() {
        val clock = AtomicLong(0)
        val seen = CopyOnWriteArrayList<LinkedPhone?>()
        val links = PhoneLinks(clock = { clock.get() }, goneAfterMs = 9_000, onChange = { seen += it })
        links.state("tok", np("a"))
        clock.addAndGet(6_000)
        links.commands("tok", links.commands("tok", -1, 0).latest, 0) // a commands request counts as word from the phone
        clock.addAndGet(6_000)
        links.tick()
        assertTrue("12 s since the state, 6 s since the request: still linked", links.linked != null)
        clock.addAndGet(9_000)
        links.tick()
        assertNull(links.linked)
        assertNull(seen.last())
    }

    @Test fun thePhoneLettingGoEndsItAndAnotherPhoneTakesOver() {
        val (s, links) = server()
        val pixel = ConnectClient("127.0.0.1", s.boundPort, "tok")
        val galaxy = ConnectClient("127.0.0.1", s.boundPort, "tok2")
        pixel.linkState(np("a"))
        links!!.send(LinkAction.NEXT)
        galaxy.linkState(np("b").copy(phoneName = "Galaxy"))
        assertEquals("Galaxy", links.linked?.phoneName)
        // The press meant for the Pixel isn't the Galaxy's.
        val mark = galaxy.linkCommands(-1, 0).latest
        assertEquals(emptyList<LinkCommand>(), galaxy.linkCommands(mark, 0).commands)
        // The Pixel's held request gets nothing once it isn't the linked phone.
        assertEquals(emptyList<LinkCommand>(), pixel.linkCommands(0, 0).commands)
        galaxy.linkEnd()
        assertNull(links.linked)
    }

    @Test fun positionMovesOnWhilePlayingAndStaysWhilePaused() {
        val linked = LinkedPhone("tok", np("a", playing = true, at = 10_000), receivedAt = 1_000)
        assertEquals(12_500L, linked.positionAt(3_500))
        assertEquals(191_000L, linked.positionAt(1_000_000))
        val paused = linked.copy(nowPlaying = np("a", playing = false, at = 10_000))
        assertEquals(10_000L, paused.positionAt(3_500))
    }

    @Test fun strangersAndOldComputersAreRefused() {
        val (s, _) = server()
        try {
            ConnectClient("127.0.0.1", s.boundPort, "nope").linkState(np("a"))
            fail("an unpaired phone was heard")
        } catch (_: ConnectRefused) {
        }
        val (old, _) = server(links = null)
        try {
            ConnectClient("127.0.0.1", old.boundPort, "tok").linkState(np("a"))
            fail("a computer without the link answered")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("404"))
        }
    }

    @Test fun theHeldRequestDoesNotHoldUpPlayOrStatus() {
        val (s, _) = server()
        val phone = ConnectClient("127.0.0.1", s.boundPort, "tok")
        phone.linkState(np("a"))
        val mark = phone.linkCommands(-1, 0).latest
        val pool = Executors.newSingleThreadExecutor()
        val held = pool.submit<LinkCommands> { phone.linkCommands(mark, 4_000) }
        Thread.sleep(200)
        val t0 = System.nanoTime()
        ConnectClient("127.0.0.1", s.boundPort, "tok2", session = "s1").status()
        assertTrue("status answered while the link request is held", (System.nanoTime() - t0) / 1_000_000 < 1_000)
        held.get(6, TimeUnit.SECONDS)
        pool.shutdown()
    }

    @Test fun jsonRoundTrips() {
        val a = np("$$$ (feat. Normani)")
        assertEquals(a, PhoneNowPlaying.fromJson(a.toJson()))
        val none = a.copy(track = null)
        assertEquals(none, PhoneNowPlaying.fromJson(none.toJson()))
        val c = LinkCommands(listOf(LinkCommand(3, LinkAction.SEEK, 12_000), LinkCommand(4, LinkAction.REPEAT)), 4)
        assertEquals(c, LinkCommands.fromJson(c.toJson()))
    }

    @Test fun invalidOrNullVolumeIsIgnoredInsteadOfNaN() {
        val valid = np("a").copy(volume = 0.65f)
        assertEquals(0.65f, PhoneNowPlaying.fromJson(valid.toJson())?.volume)

        val nanVolume = np("a").copy(volume = Float.NaN)
        assertNull(PhoneNowPlaying.fromJson(nanVolume.toJson())?.volume)

        val nullJson = """{"phone":"Pixel","positionMs":0,"durationMs":1000,"playing":true,"shuffle":false,"repeat":"off","volume":null}"""
        assertNull(PhoneNowPlaying.fromJson(nullJson)?.volume)

        val badJson = """{"phone":"Pixel","positionMs":0,"durationMs":1000,"playing":true,"shuffle":false,"repeat":"off","volume":"oops"}"""
        assertNull(PhoneNowPlaying.fromJson(badJson)?.volume)

        val cmdValid = LinkCommand(1, LinkAction.VOLUME, volume = 0.4f)
        assertEquals(0.4f, LinkCommand.fromJson(cmdValid.toJsonObject())?.volume)

        val cmdNan = LinkCommand(2, LinkAction.VOLUME, volume = Float.NaN)
        assertNull(LinkCommand.fromJson(cmdNan.toJsonObject())?.volume)

        val cmdNull = org.json.JSONObject("""{"seq":3,"action":"volume","volume":null}""")
        assertNull(LinkCommand.fromJson(cmdNull)?.volume)
    }
}
