package com.harmony.core.remote

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/** Connect when things go wrong: guessed codes, lost answers, and a listening socket that breaks. */
class ConnectResilienceTest {
    private val closers = mutableListOf<AutoCloseable>()

    @After fun tearDown() = closers.reversed().forEach { runCatching { it.close() } }

    // ---- The pairing code -----------------------------------------------------------

    private fun wrongFor(p: Pairing) = if (p.code == "0000") "1111" else "0000"

    @Test fun `guessing the code changes it and stops pairing for a while, longer each time`() {
        var now = 0L
        var shown = 0
        val pairing = Pairing(clock = { now }, onCodeChanged = { shown++ })
        val first = pairing.code
        repeat(Pairing.MAX_WRONG) { assertNull(pairing.pair(PairRequest(wrongFor(pairing), "x"))) }
        assertNotEquals(first, pairing.code)
        assertEquals("the new code must reach the screen", 1, shown)
        // Even the right one, until the pause ends.
        assertNull(pairing.pair(PairRequest(pairing.code, "x")))
        now += Pairing.FIRST_PAUSE_MS
        repeat(Pairing.MAX_WRONG) { assertNull(pairing.pair(PairRequest(wrongFor(pairing), "x"))) }
        now += Pairing.FIRST_PAUSE_MS
        assertNull("the second pause is longer", pairing.pair(PairRequest(pairing.code, "x")))
        now += Pairing.FIRST_PAUSE_MS
        assertNotNull(pairing.pair(PairRequest(pairing.code, "Pixel 8")))
    }

    @Test fun `an hour of guessing gets nowhere near all the codes`() {
        var now = 0L
        val pairing = Pairing(clock = { now })
        var tries = 0
        while (now < 3_600_000) {
            val before = pairing.code
            pairing.pair(PairRequest(wrongFor(pairing), "x"))
            if (pairing.code != before) tries += Pairing.MAX_WRONG
            now += 100
        }
        assertTrue("$tries of 10000 codes tried", tries in 1..100)
    }

    @Test fun `a mistyped code or two doesn't get in the way`() {
        val pairing = Pairing()
        repeat(Pairing.MAX_WRONG - 1) { pairing.pair(PairRequest(wrongFor(pairing), "x")) }
        assertNotNull(pairing.pair(PairRequest(pairing.code, "Pixel 8")))
    }

    // ---- Presses on the computer ---------------------------------------------------

    private class Buttons : RemoteRenderer {
        val pressed = ArrayDeque<RemoteRequest>()
        override fun play(request: PlayRequest) = Unit
        override fun control(request: ControlRequest) = Unit
        override fun setVolume(volume: Float) = Unit
        override fun status() = RemoteStatus(RemoteState.PLAYING, "1", 0, 1, 1f, null, pressed.toList().also { pressed.clear() })
        override fun disconnect(phoneName: String?) = Unit
    }

    private val buttons = Buttons()
    private val receiver = ConnectReceiver({ PcInfo("pc", "PC", 0) }, Pairing(mapOf("tok" to "Pixel 8")), buttons)

    private fun ask(path: String, query: Map<String, String> = emptyMap(), body: String = ""): RemoteStatus {
        val post = body.isNotEmpty()
        val r = receiver.handle(HttpRequest(if (post) "POST" else "GET", path, query, mapOf(Connect.TOKEN_HEADER.lowercase() to "tok"), body.toByteArray(), InetAddress.getLoopbackAddress()))
        return RemoteStatus.fromJson(r.text())!!
    }

    private fun HttpResponse.text() = java.io.ByteArrayOutputStream().also { writeBody(it) }.toString()

    @Test fun `a press whose answer got lost comes again, and only once after it arrived`() {
        buttons.pressed += RemoteRequest.NEXT
        val lost = ask(Connect.PATH_STATUS, mapOf("seen" to "0"))
        assertEquals(listOf(RemoteRequest.NEXT), lost.requests)
        // The phone never got that: it says what it had, and gets it again, with what came since.
        buttons.pressed += RemoteRequest.SHUFFLE
        val again = ask(Connect.PATH_STATUS, mapOf("seen" to "0"))
        assertEquals(listOf(RemoteRequest.NEXT, RemoteRequest.SHUFFLE), again.requests)
        val after = ask(Connect.PATH_STATUS, mapOf("seen" to again.requestsSeq.toString()))
        assertEquals(emptyList<RemoteRequest>(), after.requests)
    }

    @Test fun `an answer to something else doesn't swallow a press`() {
        buttons.pressed += RemoteRequest.NEXT
        assertEquals(emptyList<RemoteRequest>(), ask(Connect.PATH_CONTROL, body = ControlRequest(ControlAction.PAUSE).toJson()).requests)
        assertEquals(listOf(RemoteRequest.NEXT), ask(Connect.PATH_STATUS, mapOf("seen" to "0")).requests)
    }

    @Test fun `an older phone, which can't say what it has, gets each press once`() {
        buttons.pressed += RemoteRequest.NEXT
        assertEquals(listOf(RemoteRequest.NEXT), ask(Connect.PATH_STATUS).requests)
        assertEquals(emptyList<RemoteRequest>(), ask(Connect.PATH_STATUS).requests)
    }

    @Test fun `presses after the computer restarted aren't taken for old ones`() {
        buttons.pressed += RemoteRequest.NEXT
        val before = ask(Connect.PATH_STATUS, mapOf("seen" to "0")).requestsSeq
        Thread.sleep(5)
        val restarted = ConnectReceiver({ PcInfo("pc", "PC", 0) }, Pairing(mapOf("tok" to "Pixel 8")), buttons)
        buttons.pressed += RemoteRequest.PREVIOUS
        val r = restarted.handle(HttpRequest("GET", Connect.PATH_STATUS, mapOf("seen" to before.toString()), mapOf(Connect.TOKEN_HEADER.lowercase() to "tok"), ByteArray(0), InetAddress.getLoopbackAddress()))
        assertEquals(listOf(RemoteRequest.PREVIOUS), RemoteStatus.fromJson(r.text())!!.requests)
    }

    @Test fun `the phone's client tells the computer what it already has`() {
        val server = MiniHttpServer(0, "t", receiver::handle).start().also { closers += it }
        val phone = ConnectClient("127.0.0.1", server.boundPort, "tok")
        buttons.pressed += RemoteRequest.NEXT
        assertEquals(listOf(RemoteRequest.NEXT), phone.status().requests)
        assertEquals(emptyList<RemoteRequest>(), phone.status().requests)
    }

    @Test fun `a linked phone gets the presses made after the computer restarted`() {
        fun playing() = PhoneNowPlaying("Pixel 8", null, 0, 0, playing = true)
        val before = PhoneLinks().apply { state("tok", playing()); repeat(5) { send(LinkAction.NEXT) } }
        val mark = before.commands("tok", after = 0, waitMs = 0).latest
        Thread.sleep(20)
        val restarted = PhoneLinks().apply { state("tok", playing()); send(LinkAction.PAUSE) }
        assertEquals(listOf(LinkAction.PAUSE), restarted.commands("tok", after = mark, waitMs = 0).commands.map { it.action })
    }

    // ---- The listening socket ------------------------------------------------------

    private fun MiniHttpServer.answers(): Boolean = runCatching {
        (URL("http://127.0.0.1:$boundPort/").openConnection() as HttpURLConnection).run { connectTimeout = 1_000; readTimeout = 1_000; responseCode == 200 }
    }.getOrDefault(false)

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) { check(System.nanoTime() < end) { "no $what" }; Thread.sleep(20) }
    }

    @Test fun `the server goes on after an accept fails`() {
        val failing = AtomicInteger(3)
        val server = MiniHttpServer(0, "t") { HttpResponse.text(200, "ok") }
        server.newSocket = {
            object : ServerSocket() {
                override fun accept(): Socket = if (failing.getAndDecrement() > 0) throw IOException("network down") else super.accept()
            }
        }
        server.start().also { closers += it }
        waitFor("answer") { server.answers() }
    }

    @Test fun `a socket that broke for good is replaced on the same port`() {
        val made = AtomicInteger()
        val server = MiniHttpServer(0, "t") { HttpResponse.text(200, "ok") }
        server.newSocket = {
            if (made.incrementAndGet() > 1) ServerSocket()
            else object : ServerSocket() { override fun accept(): Socket = throw IOException("broken") }
        }
        server.start().also { closers += it }
        val port = server.boundPort
        waitFor("answer") { server.answers() }
        assertEquals("phones know this port", port, server.boundPort)
        assertTrue(made.get() >= 2)
    }
}
