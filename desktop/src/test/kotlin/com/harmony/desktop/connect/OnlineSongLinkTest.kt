package com.harmony.desktop.connect

import com.harmony.core.remote.ConnectClient
import com.harmony.core.remote.ControlAction
import com.harmony.core.remote.ControlRequest
import com.harmony.core.remote.FileRangeSource
import com.harmony.core.remote.HttpResponse
import com.harmony.core.remote.MiniHttpServer
import com.harmony.core.remote.PlayRequest
import com.harmony.core.remote.RemoteState
import com.harmony.core.remote.RemoteTrack
import com.harmony.core.remote.cache.CacheLimits
import com.harmony.core.remote.cache.MediaCache
import com.harmony.desktop.engine.AudioEngine
import com.harmony.desktop.engine.CountingSink
import com.harmony.desktop.engine.FfmpegTools
import com.harmony.desktop.player.PlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.DatagramSocket
import kotlin.math.abs

/** An online song of the phone ("ytm:<video id>", YouTube's own .m4a) played on the computer, over real HTTP. */
class OnlineSongLinkTest {
    private val dir = createTempDir("harmony-online-link")

    @Before fun ffmpeg() = assumeTrue(runCatching { ProcessBuilder(FfmpegTools.ffmpeg, "-version").start().waitFor() == 0 }.getOrDefault(false))

    private fun song(id: String, seconds: Int, codec: String, ext: String) = File(dir, "$id.$ext").also { f ->
        val p = ProcessBuilder(FfmpegTools.ffmpeg, "-loglevel", "error", "-y", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100:duration=$seconds", "-c:a", codec, f.path)
            .redirectErrorStream(true).start()
        p.inputStream.readBytes()
        check(p.waitFor() == 0)
    }

    private inner class Rig(val files: Map<String, File>) : AutoCloseable {
        // As PhoneFileServer: the id url-encoded in the path, the file read when asked for.
        val phone = MiniHttpServer(0, "phone-files") { req ->
            val f = files[req.path.removePrefix("/track/")]
            if (f == null || !f.isFile) HttpResponse.text(404, "gone")
            else HttpResponse.ranged(FileRangeSource(f), req.header("Range"), "audio/mp4", req.header("If-Range"), req.header("If-None-Match"))
        }.start()
        val engine = AudioEngine({ CountingSink(realTime = true) })
        val cache = MediaCache(File(dir, "cache").apply { mkdirs() }, { CacheLimits(maxBytes = 1L shl 30) })
        val player = PlayerController(engine, cache)
        val host = ConnectHost("pc-1", { "Test PC" }, player, emptyMap(), {}, httpPort = 0, discoveryPort = DatagramSocket().use { it.localPort }).also { it.start() }
        val client = ConnectClient("127.0.0.1", host.state.value.port, session = "s1").also { it.pair(host.state.value.code, "Phone") }
        fun track(key: String, ms: Long) = RemoteTrack(key, key, "Artist", "", ms, "http://127.0.0.1:${phone.boundPort}/track/${key.replace(":", "%3A")}", key = "dev:phone:$key")
        override fun close() { host.close(); engine.stop(); phone.close(); cache.close() }
    }

    private fun waitFor(what: String, timeoutMs: Long = 10_000, check: () -> Boolean): Long {
        val t = System.nanoTime()
        while (!check()) {
            if ((System.nanoTime() - t) / 1_000_000 > timeoutMs) throw AssertionError("timed out: $what")
            Thread.sleep(5)
        }
        return (System.nanoTime() - t) / 1_000_000
    }

    @Test fun `online songs play on the computer, stay in step and follow on`() {
        val a = "ytm:aaaaaaaaaa1"; val b = "ytm:bbbbbbbbb_-"
        Rig(mapOf(a to song("a", 8, "aac", "m4a"), b to song("b", 4, "flac", "flac"))).use { r ->
            r.client.play(PlayRequest(r.track(a, 8_000), 0, true, "Phone", upNext = listOf(r.track(b, 4_000)), autoAdvance = true))
            println("SYNC start: ${waitFor("playing") { r.client.status().state == RemoteState.PLAYING }} ms")
            waitFor("both copies") { r.cache.localFor("dev:phone:$a") != null && r.cache.localFor("dev:phone:$b") != null }

            // The phone's guess (its clock from one read) against the computer, for 3 s.
            val p0 = r.client.status().positionMs; val t0 = System.nanoTime(); var worst = 0L
            repeat(30) { Thread.sleep(100); worst = maxOf(worst, abs(p0 + (System.nanoTime() - t0) / 1_000_000 - r.client.status().positionMs)) }
            println("SYNC worst drift in 3 s: $worst ms")
            assertTrue("drift $worst", worst < 250)

            r.client.control(ControlRequest(ControlAction.PAUSE))
            println("SYNC pause: ${waitFor("paused") { r.client.status().state == RemoteState.PAUSED }} ms")
            r.client.control(ControlRequest(ControlAction.SEEK, 6_000))
            println("SYNC seek: ${waitFor("sought") { abs(r.client.status().positionMs - 6_000) < 100 }} ms")
            r.client.control(ControlRequest(ControlAction.PLAY))
            println("SYNC play: ${waitFor("playing again") { r.client.status().state == RemoteState.PLAYING }} ms")
            r.client.volume(0.4f)
            assertEquals(0.4f, r.client.status().volume, 0.01f)

            waitFor("the next online song") { r.client.status().trackId == b }
            assertEquals(RemoteState.PLAYING, r.client.status().state)
            waitFor("its end") { r.client.status().state == RemoteState.ENDED }
        }
    }

    @Test fun `an online song whose file the phone has dropped is reported, not waited for`() {
        val a = "ytm:aaaaaaaaaa1"; val gone = "ytm:ccccccccccc"
        Rig(mapOf(a to song("a", 3, "aac", "m4a"))).use { r ->
            r.client.play(PlayRequest(r.track(gone, 8_000), 0, true, "Phone"))
            println("SYNC missing file: ${waitFor("the error", 30_000) { r.client.status().state == RemoteState.ERROR }} ms · ${r.client.status().error}")
            assertNotNull(r.client.status().error)
            // The computer isn't stuck on it.
            r.client.play(PlayRequest(r.track(a, 3_000), 0, true, "Phone", upNext = listOf(r.track(gone, 8_000)), autoAdvance = true))
            waitFor("playing") { r.client.status().state == RemoteState.PLAYING }
            // Going on by itself to a song that isn't there says so too, naming that song.
            waitFor("the error of the next song") { r.client.status().let { it.trackId == gone && it.state == RemoteState.ERROR } }
        }
    }
}
