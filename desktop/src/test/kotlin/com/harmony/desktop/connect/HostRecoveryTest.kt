package com.harmony.desktop.connect

import com.harmony.core.remote.ControlRequest
import com.harmony.core.remote.Discovery
import com.harmony.core.remote.PlayRequest
import com.harmony.core.remote.RemoteRenderer
import com.harmony.core.remote.RemoteState
import com.harmony.core.remote.RemoteStatus
import com.harmony.core.remote.ServedMedia
import com.harmony.desktop.library.LocalTrack
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Collections

/** This computer's side of Connect when Windows, the network or ffmpeg get in the way. */
class HostRecoveryTest {
    private val closers = mutableListOf<AutoCloseable>()

    @After fun tearDown() = closers.reversed().forEach { runCatching { it.close() } }

    private object Silent : RemoteRenderer {
        override fun play(request: PlayRequest) = Unit
        override fun control(request: ControlRequest) = Unit
        override fun setVolume(volume: Float) = Unit
        override fun status() = RemoteStatus(RemoteState.IDLE)
        override fun disconnect(phoneName: String?) = Unit
    }

    private fun waitFor(what: String, limitMs: Long = 8_000, done: () -> Boolean) {
        val end = System.nanoTime() + limitMs * 1_000_000
        while (!done()) { check(System.nanoTime() < end) { "no $what" }; Thread.sleep(20) }
    }

    @Test fun `discovery that couldn't start is tried again, so phones find the computer without a restart`() {
        // Another program holds the port, alone.
        val other = DatagramSocket(null).apply { reuseAddress = false; bind(InetSocketAddress(0)) }.also { closers += it }
        val port = other.localPort
        val log = Collections.synchronizedList(mutableListOf<String>())
        val host = ConnectHost("pc-1", { "PC" }, Silent, emptyMap(), {}, httpPort = 0, discoveryPort = port, retryMs = 100, log = { log += it }).also { closers += it }
        host.start()
        waitFor("a failure in the log") { log.any { "discovery" in it } }
        other.close()
        fun found() = Discovery.find(300, listOf(InetAddress.getLoopbackAddress()), port, usbPort = null).firstOrNull()?.id
        waitFor("the computer") { found() == "pc-1" }
    }

    @Test fun `a conversion that hangs is stopped, and the next song still converts`() {
        val dir = createTempDir("harmony-media").also { d -> closers += AutoCloseable { d.deleteRecursively() } }
        // Stands in for an ffmpeg that never ends and never closes its output.
        val stuck = File(dir, "stuck.cmd").apply { writeText("@ping -n 30 127.0.0.1\r\n") }
        val songs = listOf("a", "b").map { n -> File(dir, "$n.ape").apply { writeText("x") }.let { LocalTrack(it.path, n, "", "", codec = "ape", modified = it.lastModified()) } }
        val log = Collections.synchronizedList(mutableListOf<String>())
        val media = PcMedia({ songs }, File(dir, "out"), ffmpeg = { stuck.path }, convertLimitMs = 400, log = { log += it }).also { closers += it }
        songs.forEach { assertTrue(media(PcMedia.idFor(it)) is ServedMedia.Preparing) }
        waitFor("both given up") { log.count { "took too long" in it } == 2 }
        assertEquals(ServedMedia.Missing, media(PcMedia.idFor(songs[0])))
    }
}
