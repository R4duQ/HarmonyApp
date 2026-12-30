package com.harmony.core.remote

import com.harmony.core.remote.RemoteCommands.Kind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What the phone tells the computer, over a network that fails, stalls and answers late. */
class RemoteCommandsTest {
    private val net = Executors.newSingleThreadScheduledExecutor()
    private val arrived = Collections.synchronizedList(mutableListOf<String>())
    private val failures = Collections.synchronizedList(mutableListOf<String>())
    private val pc = ConnectClient("127.0.0.1", 1)
    private val commands = RemoteCommands(net, onFailure = { _, e -> failures += e.message ?: "" }).also { it.open() }

    @After fun tearDown() { net.shutdownNow() }

    private fun send(kind: Kind, name: String, failTimes: Int = 0, error: () -> Exception = { IOException("timeout") }) {
        var left = failTimes
        commands.send(kind, pc) {
            if (left-- > 0) throw error()
            arrived += name
        }
    }

    /** The network thread, held until the latch opens: what is sent meanwhile waits. */
    private fun stalled(): CountDownLatch {
        val go = CountDownLatch(1)
        val busy = CountDownLatch(1)
        net.execute { busy.countDown(); go.await() }
        assertTrue(busy.await(5, TimeUnit.SECONDS))
        return go
    }

    private fun waitFor(what: String, limitMs: Long = 8_000, done: () -> Boolean) {
        val end = System.nanoTime() + limitMs * 1_000_000
        while (!done()) { check(System.nanoTime() < end) { "no $what; arrived $arrived" }; Thread.sleep(5) }
    }

    @Test fun `a pause pressed while the network hiccups still arrives`() {
        send(Kind.PLAYING, "pause", failTimes = 2)
        waitFor("pause") { arrived.toList() == listOf("pause") }
        assertEquals(listOf("timeout", "timeout"), failures.toList())
        waitFor("quiet") { !commands.pending }
    }

    @Test fun `only the newest of each kind goes out, songs before seeks before volume`() {
        val go = stalled()
        repeat(20) { send(Kind.VOLUME, "volume $it") }
        repeat(5) { send(Kind.SEEK, "seek $it") }
        send(Kind.PLAYING, "pause")
        go.countDown()
        waitFor("all") { arrived.size >= 3 && !commands.pending }
        assertEquals(listOf("seek 4", "pause", "volume 19"), arrived.toList())
    }

    @Test fun `a new song replaces the seeks and pauses meant for the one before, but not the volume`() {
        val go = stalled()
        send(Kind.SEEK, "old seek")
        send(Kind.PLAYING, "old pause")
        send(Kind.VOLUME, "volume")
        send(Kind.PLAY, "song")
        go.countDown()
        waitFor("all") { arrived.size >= 2 && !commands.pending }
        assertEquals(listOf("song", "volume"), arrived.toList())
    }

    @Test fun `a retry never overwrites something newer`() {
        val go = stalled()
        send(Kind.PLAYING, "pause", failTimes = 1)
        // Pressed play again while the pause was failing on the wire.
        net.execute { send(Kind.PLAYING, "resume") }
        go.countDown()
        waitFor("resume") { "resume" in arrived }
        waitFor("quiet") { !commands.pending }
        assertEquals("resume", arrived.last())
        assertTrue("the old pause came after the resume: $arrived", arrived.indexOf("pause") < arrived.indexOf("resume"))
    }

    @Test fun `a refusal isn't tried again`() {
        send(Kind.PLAY, "song", failTimes = 9) { IOException("HTTP 401: no") }
        waitFor("refusal") { failures.isNotEmpty() }
        waitFor("quiet") { !commands.pending }
        Thread.sleep(700)
        assertEquals(1, failures.size)
        assertEquals(emptyList<String>(), arrived.toList())
    }

    @Test fun `after the hand-back nothing left waiting starts the computer again`() {
        send(Kind.PLAYING, "play", failTimes = 1)
        waitFor("a failure") { failures.isNotEmpty() }
        commands.close()
        send(Kind.PLAY, "late song")
        Thread.sleep(900)
        assertEquals(emptyList<String>(), arrived.toList())
        assertFalse(commands.pending)
    }

    @Test fun `a play whose answer got lost isn't started over once the computer plays it`() {
        send(Kind.PLAY, "song", failTimes = 1)
        waitFor("a failure") { failures.isNotEmpty() }
        commands.playArrived()
        Thread.sleep(700)
        assertEquals(emptyList<String>(), arrived.toList())
        assertFalse(commands.pending)
    }

    @Test fun `a status asked for before a command is known to be old`() {
        val before = commands.stamp
        send(Kind.SEEK, "seek")
        waitFor("seek") { arrived.isNotEmpty() && !commands.pending }
        assertTrue(commands.stamp != before)
    }
}
