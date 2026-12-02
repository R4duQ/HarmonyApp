package com.harmony.core.remote

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/** The phone's link loop against the computer's routes, on real sockets. */
class PhoneLinkClientTest {
    private val closers = mutableListOf<AutoCloseable>()
    @After fun tearDown() = closers.asReversed().forEach { runCatching { it.close() } }

    private object Silent : RemoteRenderer {
        override fun play(request: PlayRequest) {}
        override fun control(request: ControlRequest) {}
        override fun setVolume(volume: Float) {}
        override fun status() = RemoteStatus(RemoteState.IDLE, null, 0, 0, 1f)
        override fun disconnect(phoneName: String?) {}
    }

    private fun computer(links: PhoneLinks, port: Int = 0, withLink: Boolean = true): MiniHttpServer {
        val receiver = ConnectReceiver({ PcInfo("pc-1", "PC", 0) }, Pairing(mapOf("tok" to "Pixel")), Silent, links = links.takeIf { withLink })
        return MiniHttpServer(port, "test-link", receiver::handle).start().also { closers += it }
    }

    private val playing = AtomicReference(np("sdp interlude"))
    private val done = CopyOnWriteArrayList<LinkAction>()
    private val states = CopyOnWriteArrayList<PhoneLinkClient.State>()

    private fun np(title: String, playing: Boolean = true) = PhoneNowPlaying(
        "Pixel", RemoteTrack("7", title, "Travis Scott", "Birds", 191_000, url = ""), 41_000, 191_000, playing,
    )

    private fun phone(port: Int, token: String = "tok", giveUpMs: Long = 20_000, heartbeatMs: Long = 4_000) = PhoneLinkClient(
        ConnectClient("127.0.0.1", port, token, timeoutMs = 1_000),
        snapshot = { playing.get() },
        onCommand = { done += it.action },
        onState = { states += it },
        heartbeatMs = heartbeatMs,
        waitMs = 1_000,
        giveUpAfterMs = giveUpMs,
    ).start().also { closers += it }

    private fun waitFor(what: String, ms: Long = 5_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(10)
        }
    }

    @Test fun thePhoneShowsAtOnceAndAChangeFollowsAtOnce() {
        val links = PhoneLinks()
        val pc = computer(links)
        val t0 = System.nanoTime()
        phone(pc.boundPort)
        waitFor("linked") { links.linked?.nowPlaying?.track?.title == "sdp interlude" }
        assertTrue("first state within half a second", (System.nanoTime() - t0) / 1_000_000 < 500)
        val link = closers.last() as PhoneLinkClient
        playing.set(np("$$$ (feat. Normani)", playing = false))
        val t1 = System.nanoTime()
        link.poke()
        waitFor("the change arrived") { links.linked?.nowPlaying?.track?.title == "$$$ (feat. Normani)" }
        assertTrue("a change within 300 ms", (System.nanoTime() - t1) / 1_000_000 < 300)
        assertEquals(false, links.linked?.nowPlaying?.playing)
    }

    @Test fun aPressOnTheComputerIsDoneOnThePhoneOnceAndInOrder() {
        val links = PhoneLinks()
        val pc = computer(links)
        phone(pc.boundPort)
        waitFor("linked") { links.linked != null && states.contains(PhoneLinkClient.State.LINKED) }
        Thread.sleep(150) // the poller has its mark and holds a request
        val t0 = System.nanoTime()
        links.send(LinkAction.PAUSE)
        waitFor("pause done") { done.contains(LinkAction.PAUSE) }
        assertTrue("within 300 ms", (System.nanoTime() - t0) / 1_000_000 < 300)
        links.send(LinkAction.NEXT)
        links.send(LinkAction.NEXT)
        links.send(LinkAction.PLAY)
        waitFor("all done") { done.size == 4 }
        Thread.sleep(1_500) // another held request or two: nothing again
        assertEquals(listOf(LinkAction.PAUSE, LinkAction.NEXT, LinkAction.NEXT, LinkAction.PLAY), done.toList())
    }

    @Test fun theHeartbeatKeepsThePhoneShownWhileNothingChanges() {
        val links = PhoneLinks(goneAfterMs = 1_500)
        val pc = computer(links)
        phone(pc.boundPort, heartbeatMs = 400)
        waitFor("linked") { links.linked != null }
        repeat(8) {
            Thread.sleep(400)
            links.tick()
            assertTrue("still shown after ${(it + 1) * 400} ms", links.linked != null)
        }
    }

    @Test fun aComputerThatRestartsIsFoundAgain() {
        val links = PhoneLinks()
        var pc = computer(links)
        val port = pc.boundPort
        phone(port)
        waitFor("linked") { links.linked != null }
        pc.close()
        waitFor("noticed") { states.contains(PhoneLinkClient.State.RECONNECTING) }
        val again = PhoneLinks()
        pc = computer(again, port)
        waitFor("linked again", 10_000) { again.linked?.nowPlaying?.track?.title == "sdp interlude" }
        again.send(LinkAction.NEXT)
        waitFor("works again") { done.contains(LinkAction.NEXT) }
    }

    @Test fun aComputerAwayTooLongEndsTheLinkForItsOwnerToLookAgain() {
        val links = PhoneLinks()
        val pc = computer(links)
        phone(pc.boundPort, giveUpMs = 1_000)
        waitFor("linked") { links.linked != null }
        pc.close()
        waitFor("gave up", 8_000) { states.contains(PhoneLinkClient.State.LOST) }
    }

    @Test fun anUnpairedPhoneAndAnOlderComputerStopForGood() {
        val links = PhoneLinks()
        phone(computer(links).boundPort, token = "nope")
        waitFor("refused") { states.contains(PhoneLinkClient.State.REFUSED) }
        assertNull(links.linked)
        states.clear()
        phone(computer(links, withLink = false).boundPort)
        waitFor("unsupported") { states.contains(PhoneLinkClient.State.UNSUPPORTED) }
    }

    @Test fun closingLetsTheComputerKnow() {
        val links = PhoneLinks()
        val pc = computer(links)
        val link = phone(pc.boundPort)
        waitFor("linked") { links.linked != null }
        link.close()
        waitFor("the computer stopped showing the phone") { links.linked == null }
    }
}
