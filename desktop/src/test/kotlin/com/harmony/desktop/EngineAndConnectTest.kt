package com.harmony.desktop

import com.harmony.core.remote.ConnectClient
import com.harmony.core.remote.ControlAction
import com.harmony.core.remote.ControlRequest
import com.harmony.core.remote.FileRangeSource
import com.harmony.core.remote.HttpResponse
import com.harmony.core.remote.MiniHttpServer
import com.harmony.core.remote.PlayRequest
import com.harmony.core.remote.RemoteRepeat
import com.harmony.core.remote.RemoteRequest
import com.harmony.core.remote.RemoteState
import com.harmony.core.remote.RemoteTrack
import com.harmony.desktop.connect.ConnectHost
import com.harmony.desktop.engine.AudioEngine
import com.harmony.desktop.engine.CountingSink
import com.harmony.desktop.engine.EngineStatus
import com.harmony.desktop.engine.EqConfig
import com.harmony.desktop.engine.FfmpegTools
import com.harmony.desktop.library.Ffprobe
import com.harmony.desktop.library.LibraryScanner
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.PlayerController
import com.harmony.desktop.player.Repeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.net.DatagramSocket
import java.util.Collections

class EngineAndConnectTest {
    companion object {
        private lateinit var dir: File
        private lateinit var flac: File
        private lateinit var mp3: File
        private lateinit var low: File
        private lateinit var quiet: File
        private lateinit var stereo: File

        private fun ffmpegAvailable() = runCatching {
            ProcessBuilder(FfmpegTools.ffmpeg, "-version").start().waitFor() == 0
        }.getOrDefault(false)

        private fun make(out: File, seconds: Int, codecArgs: List<String>, title: String, hz: Int = 440, volume: String = "1.0") {
            val p = ProcessBuilder(
                listOf(FfmpegTools.ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "sine=frequency=$hz:sample_rate=44100:duration=$seconds") +
                    (if (volume != "1.0") listOf("-af", "volume=$volume") else emptyList()) +
                    codecArgs + listOf("-metadata", "title=$title", "-metadata", "artist=Test Artist", "-metadata", "album=Test Album", "-metadata", "track=3/9", out.absolutePath),
            ).redirectErrorStream(true).start()
            p.inputStream.readBytes()
            check(p.waitFor() == 0) { "couldn't make $out" }
        }

        @BeforeClass @JvmStatic fun makeFiles() {
            assumeTrue("ffmpeg is needed: pass -PffmpegDir", ffmpegAvailable())
            dir = createTempDir("harmony-desktop-test")
            flac = File(dir, "tone.flac").also { make(it, 3, listOf("-c:a", "flac"), "Tone Song") }
            mp3 = File(dir, "sub/tone.mp3").also { it.parentFile.mkdirs(); make(it, 2, listOf("-c:a", "libmp3lame", "-b:a", "192k"), "Short Tone") }
            // Apart from the library folder the scanner test reads.
            val extra = createTempDir("harmony-desktop-extra")
            low = File(extra, "low.wav").also { make(it, 3, listOf("-c:a", "pcm_s16le"), "Low", hz = 60, volume = "0.25") }
            // About -37 dB RMS (the generator is at 1/8 of full scale).
            quiet = File(extra, "quiet.wav").also { make(it, 12, listOf("-c:a", "pcm_s16le"), "Quiet", hz = 1000, volume = "0.15") }
            // 440 Hz on the left, 660 Hz on the right.
            stereo = File(extra, "stereo.wav").also { out ->
                val p = ProcessBuilder(
                    FfmpegTools.ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
                    "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=3",
                    "-f", "lavfi", "-i", "sine=frequency=660:sample_rate=48000:duration=3",
                    "-filter_complex", "amerge=inputs=2", "-c:a", "pcm_s16le", out.absolutePath,
                ).redirectErrorStream(true).start()
                p.inputStream.readBytes()
                check(p.waitFor() == 0) { "couldn't make $out" }
            }
        }

        /** The decoded output of [eq] on [file], after the first second (the filters settling). */
        private fun render(file: File, eq: EqConfig): ShortArray {
            val sink = CountingSink()
            val engine = AudioEngine({ sink })
            engine.eq = eq
            engine.volume = 1f
            engine.load(file.absolutePath, 0, play = true)
            val end = System.currentTimeMillis() + 20_000
            while (engine.state.value.status != EngineStatus.ENDED && System.currentTimeMillis() < end) Thread.sleep(10)
            val bytes = as16(synchronized(sink.written) { sink.written.toByteArray() })
            val skip = 48_000 * 4
            return ShortArray(((bytes.size - skip) / 2).coerceAtLeast(0)) { i ->
                ((bytes[skip + 2 * i + 1].toInt() shl 8) or (bytes[skip + 2 * i].toInt() and 0xFF)).toShort()
            }
        }

        private fun rms(s: ShortArray, from: Int = 0, to: Int = s.size): Double {
            var sum = 0.0
            for (i in from until to) sum += s[i].toDouble() * s[i]
            return kotlin.math.sqrt(sum / (to - from).coerceAtLeast(1))
        }
    }

    private fun waitFor(timeoutMs: Long = 10_000, what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (check()) return
            Thread.sleep(20)
        }
        throw AssertionError("timed out waiting for $what")
    }

    @Test fun `ffprobe reads tags and format`() {
        val t = Ffprobe.read(flac)
        assertNotNull(t)
        t!!
        assertEquals("Tone Song", t.title)
        assertEquals("Test Artist", t.artist)
        assertEquals("Test Album", t.album)
        assertEquals(3, t.trackNumber)
        assertEquals("flac", t.codec)
        assertTrue(t.lossless)
        assertEquals(3_000.0, t.durationMs.toDouble(), 60.0)
        assertEquals("FLAC 16/44.1", t.quality)
        val m = Ffprobe.read(mp3)!!
        assertEquals("mp3", m.codec)
        assertTrue(m.quality.startsWith("MP3 19"))
    }

    @Test fun `the scanner finds songs in subfolders and reuses what it knows`() {
        // The scanner reads files on several threads at once.
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val scanner = LibraryScanner { f -> reads.incrementAndGet(); Ffprobe.read(f) }
        val first = scanner.scan(listOf(dir), emptyMap())
        assertEquals(setOf("Tone Song", "Short Tone"), first.map { it.title }.toSet())
        assertEquals(2, reads.get())
        val again = scanner.scan(listOf(dir), first.associateBy { it.path })
        assertEquals(2, again.size)
        assertEquals("nothing changed, nothing re-read", 2, reads.get())
    }

    @Test fun `the engine plays a song to its end and seeks`() {
        val sink = CountingSink()
        val engine = AudioEngine({ sink })
        var ended = 0
        engine.onEnded = { ended++ }
        engine.load(flac.absolutePath, 0, play = true, durationMs = 3_000)
        waitFor(what = "the end") { engine.state.value.status == EngineStatus.ENDED }
        assertEquals(1, ended)
        assertEquals(3.0 * 48_000, sink.frames.toDouble(), 48_000 * 0.05)

        val sink2 = CountingSink()
        val engine2 = AudioEngine({ sink2 })
        engine2.load(flac.absolutePath, 2_000, play = true, durationMs = 3_000)
        waitFor(what = "the end after a seek") { engine2.state.value.status == EngineStatus.ENDED }
        assertEquals(1.0 * 48_000, sink2.frames.toDouble(), 48_000 * 0.05)
    }

    @Test fun `the equalizer changes the sound and keeps it from clipping`() {
        fun peak(eq: EqConfig): Int {
            val sink = CountingSink()
            val engine = AudioEngine({ sink })
            engine.eq = eq
            engine.volume = 1f
            engine.load(flac.absolutePath, 0, play = true)
            waitFor(what = "the end") { engine.state.value.status == EngineStatus.ENDED }
            val bytes = as16(synchronized(sink.written) { sink.written.toByteArray() })
            var max = 0
            var i = 48_000 * 4 // skip the first second, while the filters settle
            while (i + 1 < bytes.size) {
                val v = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toInt()
                max = maxOf(max, kotlin.math.abs(v))
                i += 2
            }
            return max
        }
        val flat = peak(EqConfig(enabled = false))
        // 440 Hz sits between the 310 and 600 Hz bands: lift them both a lot.
        val lifted = peak(EqConfig(enabled = true, winampGainsDb = listOf(0f, 0f, 12f, 12f, 0f, 0f, 0f, 0f, 0f, 0f)))
        assertTrue("flat $flat lifted $lifted", lifted > flat * 1.5)
        assertTrue("never past full scale", lifted <= 32767)
    }

    @Test fun `a phone pairs, plays a song over the network, and stays in step`() {
        // The phone's side: serving the file, with ranges.
        val ranges = Collections.synchronizedList(mutableListOf<String?>())
        val phoneFiles = MiniHttpServer(0, "phone-files") { req ->
            ranges += req.header("Range")
            if (req.path == "/track/7" && req.query["t"] == "secret") HttpResponse.ranged(FileRangeSource(flac), req.header("Range"), "audio/flac")
            else HttpResponse.text(403, "no")
        }.start()
        val sink = CountingSink(realTime = true)
        val engine = AudioEngine({ sink })
        val player = PlayerController(engine)
        val udp = DatagramSocket().use { it.localPort }
        var saved: Map<String, String> = emptyMap()
        val host = ConnectHost("pc-1", { "Test PC" }, player, emptyMap(), { saved = it }, httpPort = 0, discoveryPort = udp)
        host.start()
        try {
            val state = host.state.value
            assertTrue(state.running)
            val client = ConnectClient("127.0.0.1", state.port)
            assertEquals("Test PC", client.info().name)
            client.pair(state.code, "Pixel 8")
            assertEquals(listOf("Pixel 8"), saved.values.toList())

            val track = RemoteTrack("7", "Tone Song", "Test Artist", "Test Album", 3_000, "http://127.0.0.1:${phoneFiles.boundPort}/track/7?t=secret", null, "FLAC 16/44.1")
            client.play(PlayRequest(track, 500, playing = true, phoneName = "Pixel 8"))
            waitFor(what = "playing") { client.status().state == RemoteState.PLAYING }
            assertEquals("Pixel 8", player.phone.value)
            assertEquals("Pixel 8", player.nowPlaying.value?.fromPhone)
            Thread.sleep(400)
            val playing = client.status()
            assertEquals("7", playing.trackId)
            assertTrue("position moves on: ${playing.positionMs}", playing.positionMs in 600..1_600)

            client.control(ControlRequest(ControlAction.PAUSE))
            waitFor(what = "paused") { client.status().state == RemoteState.PAUSED }
            val pausedAt = client.status().positionMs
            Thread.sleep(300)
            assertEquals("paused stays put", pausedAt.toDouble(), client.status().positionMs.toDouble(), 30.0)

            // Next pressed on the computer goes to the phone, which owns the queue.
            player.next()
            assertEquals(listOf(RemoteRequest.NEXT), client.status().requests)

            client.control(ControlRequest(ControlAction.SEEK, 2_400))
            client.control(ControlRequest(ControlAction.PLAY))
            waitFor(what = "the end") { client.status().state == RemoteState.ENDED }
            assertTrue("ffmpeg asked for byte ranges: $ranges", ranges.any { it != null && it.startsWith("bytes=") })

            client.disconnect()
            assertEquals(null, player.phone.value)
            assertEquals(RemoteState.IDLE, client.status().state)
        } finally {
            host.close()
            phoneFiles.close()
            engine.stop()
        }
    }

    @Test fun `the local queue moves on by itself without a gap, and repeat and shuffle behave`() {
        val tracks = listOf(
            LocalTrack(flac.absolutePath, "A", "X", "Y", durationMs = 3_000),
            LocalTrack(mp3.absolutePath, "B", "X", "Y", durationMs = 2_000),
        )
        val sink = CountingSink()
        val engine = AudioEngine({ sink })
        val player = PlayerController(engine)
        val statuses = Collections.synchronizedList(mutableListOf<EngineStatus>())
        val watcher = Thread {
            var last: EngineStatus? = null
            while (!Thread.currentThread().isInterrupted) {
                val st = engine.state.value.status
                if (st != last) { statuses += st; last = st }
                try { Thread.sleep(1) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; start() }
        player.playLocal(tracks, 0)
        assertEquals("B", player.nowPlaying.value?.upNext?.single()?.title)
        waitFor(what = "the second song") { player.index.value == 1 }
        assertEquals("B", player.nowPlaying.value?.title)
        waitFor(what = "the end of the queue") { engine.state.value.status == EngineStatus.ENDED }
        // The watcher polls on its own thread: let it see the end too before stopping it.
        waitFor(what = "the watcher to see the end") { synchronized(statuses) { EngineStatus.ENDED in statuses } }
        watcher.interrupt()
        watcher.join(1_000)
        assertEquals(1, player.index.value)
        // One song straight into the next: no stop, no reload in between, every frame of both.
        assertEquals("statuses $statuses", listOf(EngineStatus.LOADING, EngineStatus.PLAYING, EngineStatus.ENDED), statuses.filter { it != EngineStatus.IDLE })
        assertEquals(5.0 * 48_000, sink.frames.toDouble(), 48_000 * 0.08)
        player.cycleRepeat() // ALL
        player.next()
        assertEquals("wraps round", 0, player.index.value)
        engine.stop()
    }

    /** Silence of [ms] as PCM, ending normally (exit code 0), whatever was asked for. */
    private class ShortDecoder(private val ms: Long) : com.harmony.desktop.engine.Decoder {
        val opens = Collections.synchronizedList(mutableListOf<Pair<String, Long>>())
        override fun open(source: String, startMs: Long, sampleRate: Int, channels: Int): com.harmony.desktop.engine.DecodeStream {
            opens += source to startMs
            val bytes = ByteArray((ms * sampleRate / 1000).toInt() * channels * 4)
            return object : com.harmony.desktop.engine.DecodeStream {
                override val input = java.io.ByteArrayInputStream(bytes)
                override fun finish(): String? = null
                override fun close() {}
            }
        }
    }

    @Test fun `a phone song that stops coming is noticed and started again where it stopped`() {
        // Every open gives only a second: over the network that's a broken stream, not the end.
        val decoder = ShortDecoder(1_000)
        val engine = AudioEngine({ CountingSink() }, decoder)
        val player = PlayerController(engine)
        val t = RemoteTrack("7", "Song", "A", "B", 10_000, "http://192.0.2.1/track/7")
        player.play(PlayRequest(t, 0, playing = true, phoneName = "Pixel 8"))
        waitFor(what = "a second try") { decoder.opens.size >= 2 }
        val (source, from) = decoder.opens[1]
        assertEquals(t.url, source)
        assertTrue("started again where it stopped: $from", from in 900..1_100)
        // It gives up after a few tries rather than looping for ever.
        Thread.sleep(8_000)
        assertTrue("tries: ${decoder.opens.size}", decoder.opens.size <= 4)
        assertEquals(EngineStatus.ERROR, engine.state.value.status)
        engine.stop()
    }

    @Test fun `a phone song sent without its length gets one, and its quality`() {
        val phoneFiles = MiniHttpServer(0, "phone-files") { req ->
            if (req.path == "/track/7") HttpResponse.ranged(FileRangeSource(quiet), req.header("Range"), "audio/wav") else HttpResponse.text(404, "no")
        }.start()
        val engine = AudioEngine({ CountingSink(realTime = true) })
        val player = PlayerController(engine)
        try {
            // As a phone sends it right after a skip: no length yet.
            val a = RemoteTrack("7", "Tone Song", "Test Artist", "Test Album", 0, "http://127.0.0.1:${phoneFiles.boundPort}/track/7")
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8"))
            waitFor(what = "a length") { (player.nowPlaying.value?.durationMs ?: 0) > 0 }
            // A 12 s song (long enough to still be playing at the end of this test).
            assertEquals(12_000.0, player.nowPlaying.value!!.durationMs.toDouble(), 60.0)
            assertNotNull(player.nowPlaying.value?.quality)
            waitFor(what = "the engine to know it") { engine.state.value.durationMs > 0 }
            assertEquals(12_000.0, player.status().durationMs.toDouble(), 60.0)
            // The phone catching up with no length doesn't lose it.
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8", followUp = true))
            assertEquals(12_000.0, player.nowPlaying.value!!.durationMs.toDouble(), 60.0)
        } finally {
            engine.stop()
            phoneFiles.close()
        }
    }

    @Test fun `another sound output takes over where the song is`() {
        val sinks = Collections.synchronizedList(mutableListOf<CountingSink>())
        val engine = AudioEngine({ CountingSink(realTime = true).also { sinks += it } })
        try {
            engine.load(quiet.absolutePath, 2_000, play = true, durationMs = 12_000)
            waitFor(what = "playing") { engine.state.value.status == EngineStatus.PLAYING && engine.positionMs() > 2_300 }
            val before = engine.positionMs()
            engine.reopenOutput()
            waitFor(what = "playing again") { engine.state.value.status == EngineStatus.PLAYING && sinks.size == 2 }
            assertEquals(2, sinks.size)
            assertTrue("carries on from ${before}: ${engine.positionMs()}", engine.positionMs() >= before - 100)
            assertEquals(quiet.absolutePath, engine.state.value.source)

            // Paused, it stays paused on the new output.
            engine.pause()
            engine.reopenOutput()
            waitFor(what = "paused again") { engine.state.value.status == EngineStatus.PAUSED }
            assertEquals(3, sinks.size)
        } finally {
            engine.stop()
        }
    }

    @Test fun `shuffle and repeat pressed on the computer go to the phone, and its new queue shows`() {
        val phoneFiles = MiniHttpServer(0, "phone-files") { req ->
            if (req.path == "/track/7") HttpResponse.ranged(FileRangeSource(quiet), req.header("Range"), "audio/wav") else HttpResponse.text(404, "no")
        }.start()
        val engine = AudioEngine({ CountingSink(realTime = true) })
        val player = PlayerController(engine)
        try {
            val a = RemoteTrack("7", "Tone Song", "Test Artist", "Test Album", 12_000, "http://127.0.0.1:${phoneFiles.boundPort}/track/7")
            val b = RemoteTrack("8", "B", "X", "Y", 200_000, "")
            val c = RemoteTrack("9", "C", "X", "Y", 200_000, "")
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8", upNext = listOf(b, c), shuffle = false, repeat = RemoteRepeat.OFF))
            waitFor(what = "playing") { engine.state.value.status == EngineStatus.PLAYING }
            assertEquals(false, player.shuffle.value)
            val source = engine.state.value.source

            // Shuffle on the computer: the phone is asked, and the button answers at once.
            player.toggleShuffle()
            assertEquals(true, player.shuffle.value)
            assertEquals(listOf(RemoteRequest.SHUFFLE), player.status().requests)
            // The phone shuffles its queue and sends the new "up next": it shows, the song carries on.
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8", upNext = listOf(c, b), followUp = true, shuffle = true, repeat = RemoteRepeat.OFF))
            assertEquals(listOf("C", "B"), player.nowPlaying.value?.upNext?.map { it.title })
            assertEquals(source, engine.state.value.source)
            assertTrue("not restarted: ${engine.positionMs()}", engine.positionMs() > 0)

            // Repeat likewise.
            player.cycleRepeat()
            assertEquals(Repeat.ALL, player.repeat.value)
            assertEquals(listOf(RemoteRequest.REPEAT), player.status().requests)
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8", upNext = listOf(c, b), followUp = true, shuffle = true, repeat = RemoteRepeat.ALL))
            assertEquals(Repeat.ALL, player.repeat.value)

            // The computer's own modes were left alone, and come back when the phone lets go.
            player.disconnect("Pixel 8")
            assertEquals(false, player.shuffle.value)
            assertEquals(Repeat.OFF, player.repeat.value)

            // A phone that doesn't say its modes: still asked, the buttons stay as they are.
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8", upNext = listOf(b, c)))
            player.toggleShuffle()
            assertEquals(false, player.shuffle.value)
            assertEquals(listOf(RemoteRequest.SHUFFLE), player.status().requests)
        } finally {
            engine.stop()
            phoneFiles.close()
        }
    }

    @Test fun `the phone's song comes back after the computer's own music`() {
        val phoneFiles = MiniHttpServer(0, "phone-files") { req ->
            if (req.path == "/track/7") HttpResponse.ranged(FileRangeSource(flac), req.header("Range"), "audio/flac") else HttpResponse.text(404, "no")
        }.start()
        val engine = AudioEngine({ CountingSink(realTime = true) })
        val player = PlayerController(engine)
        try {
            val a = RemoteTrack("7", "Tone Song", "Test Artist", "Test Album", 3_000, "http://127.0.0.1:${phoneFiles.boundPort}/track/7")
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8"))
            waitFor(what = "playing") { player.status().state == RemoteState.PLAYING }
            Thread.sleep(400)
            // Music from the computer's own library takes over.
            player.playLocal(listOf(LocalTrack(mp3.absolutePath, "B", "X", "Y", durationMs = 2_000)), 0)
            assertEquals(null, player.phone.value)
            val aside = player.status()
            assertEquals("the phone sees its song paused", RemoteState.PAUSED, aside.state)
            assertEquals("7", aside.trackId)
            assertTrue("where it was: ${aside.positionMs}", aside.positionMs in 200..1_200)
            // Play on the phone brings it back.
            player.control(ControlRequest(ControlAction.PLAY))
            assertEquals("Pixel 8", player.phone.value)
            waitFor(what = "the phone's song again") { player.status().state == RemoteState.PLAYING }
            assertEquals("7", player.status().trackId)
            assertEquals("Tone Song", player.nowPlaying.value?.title)
            // Disconnecting forgets it.
            player.disconnect("Pixel 8")
            assertEquals(RemoteState.IDLE, player.status().state)
        } finally {
            engine.stop()
            phoneFiles.close()
        }
    }

    @Test fun `buttons never wait on the decoder`() {
        val slow = object : com.harmony.desktop.engine.Decoder {
            val real = com.harmony.desktop.engine.FfmpegDecoder()
            override fun open(source: String, startMs: Long, sampleRate: Int, channels: Int): com.harmony.desktop.engine.DecodeStream {
                Thread.sleep(1_500)
                return real.open(source, startMs, sampleRate, channels)
            }
        }
        val engine = AudioEngine({ CountingSink(realTime = true) }, slow)
        val t0 = System.nanoTime()
        engine.load(flac.absolutePath, 0, play = true, durationMs = 3_000)
        engine.pause()
        engine.play()
        engine.seek(1_000)
        engine.load(mp3.absolutePath, 0, play = true, durationMs = 2_000)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("five commands took $ms ms", ms < 200)
        waitFor(what = "the last one playing") { engine.state.value.status == EngineStatus.PLAYING }
        assertEquals(mp3.absolutePath, engine.state.value.source)
        engine.stop()
    }

    @Test fun `a seek is heard at once and the position follows it`() {
        val engine = AudioEngine({ CountingSink(realTime = true) })
        engine.load(flac.absolutePath, 0, play = true, durationMs = 3_000)
        waitFor(what = "playing") { engine.state.value.status == EngineStatus.PLAYING }
        Thread.sleep(300)
        engine.seek(2_000)
        waitFor(what = "playing after the seek") { engine.state.value.status == EngineStatus.PLAYING }
        Thread.sleep(200)
        val pos = engine.positionMs()
        assertTrue("position after the seek: $pos", pos in 2_050..2_500)
        engine.stop()
    }

    @Test fun `bass, treble, width and even volume each do what they say`() {
        // 60 Hz: the bass shelf lifts it by about its setting.
        val flatLow = rms(render(low, EqConfig(enabled = false)))
        val bassLow = rms(render(low, EqConfig(enabled = true, bassDb = 9f)))
        val liftDb = 20 * kotlin.math.log10(bassLow / flatLow)
        assertTrue("bass +9 dB lifted 60 Hz by $liftDb dB", liftDb in 6.0..10.0)
        // 440 Hz barely moves with the treble shelf.
        val flatMid = rms(render(flac, EqConfig(enabled = false)))
        val trebleMid = rms(render(flac, EqConfig(enabled = true, trebleDb = 9f)))
        assertTrue("treble leaves 440 Hz alone", kotlin.math.abs(20 * kotlin.math.log10(trebleMid / flatMid)) < 1.0)
        // Width 0: left and right become the same; as recorded they differ.
        fun sideRatio(s: ShortArray): Double {
            var side = 0.0
            var all = 0.0
            for (i in 0 until s.size / 2) {
                val l = s[2 * i].toDouble(); val r = s[2 * i + 1].toDouble()
                side += (l - r) * (l - r); all += l * l + r * r
            }
            return side / all.coerceAtLeast(1.0)
        }
        assertTrue("as recorded, the sides differ", sideRatio(render(stereo, EqConfig(enabled = false))) > 0.5)
        assertTrue("width 0 is mono", sideRatio(render(stereo, EqConfig(enabled = true, width = 0f))) < 0.001)
        // Even volume brings a quiet song up, slowly.
        val q = render(quiet, EqConfig(enabled = true, leveling = true))
        val early = rms(q, 0, 48_000 * 2)
        val late = rms(q, q.size - 48_000 * 2, q.size)
        val off = rms(render(quiet, EqConfig(enabled = true, leveling = false)))
        assertTrue("quiet song rises slowly: $early then $late", late > early * 1.3)
        assertTrue("to about +6 dB: ${late / off}", late / off in 1.7..2.2)
    }

    @Test fun `the analyzer shows the music as heard, before and after`() {
        val engine = AudioEngine({ CountingSink(realTime = true) })
        engine.eq = EqConfig(enabled = true, winampGainsDb = listOf(0f, 0f, 12f, 12f, 0f, 0f, 0f, 0f, 0f, 0f))
        engine.load(flac.absolutePath, 0, play = true, durationMs = 3_000)
        waitFor(what = "playing") { engine.state.value.status == EngineStatus.PLAYING }
        Thread.sleep(1_200)
        val f = engine.spectrum()
        assertNotNull(f)
        f!!
        val peak = f.after.indices.maxByOrNull { f.after[it] }!!
        val hz = com.harmony.desktop.engine.SpectrumTap.centreHz(peak)
        assertTrue("the loudest band is at the 440 Hz tone: $hz", hz in 350.0..560.0)
        assertTrue("the equalizer lifted it: ${f.before[peak]} -> ${f.after[peak]}", f.after[peak] - f.before[peak] > 4f)
        engine.stop()
    }

    @Test fun `a phone that allows it lets the computer go straight on, and fetched songs seek locally`() {
        val served = Collections.synchronizedList(mutableListOf<String>())
        val phoneFiles = MiniHttpServer(0, "phone-files") { req ->
            served += req.path
            when (req.path) {
                "/track/7" -> HttpResponse.ranged(FileRangeSource(flac), req.header("Range"), "audio/flac")
                "/track/8" -> HttpResponse.ranged(FileRangeSource(mp3), req.header("Range"), "audio/mpeg")
                else -> HttpResponse.text(404, "no")
            }
        }.start()
        val engine = AudioEngine({ CountingSink(realTime = true) })
        val cache = com.harmony.core.remote.cache.MediaCache(
            createTempDir("harmony-cache"),
            { com.harmony.core.remote.cache.CacheLimits(maxBytes = 1L shl 30) },
        )
        val player = PlayerController(engine, cache)
        try {
            val base = "http://127.0.0.1:${phoneFiles.boundPort}"
            val a = RemoteTrack("7", "Tone Song", "Test Artist", "Test Album", 3_000, "$base/track/7")
            val b = RemoteTrack("8", "Short Tone", "Test Artist", "Test Album", 2_000, "$base/track/8")
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8", upNext = listOf(b), autoAdvance = true))
            waitFor(what = "playing") { player.status().state == RemoteState.PLAYING }
            // Both songs are fetched in the background; a seek then plays from the copy.
            // Older phones send no content key: the computer names the songs by phone and id.
            val keyA = "phone:Pixel 8:7"
            val keyB = "phone:Pixel 8:8"
            waitFor(what = "the copies") { cache.localFor(keyA) != null && cache.localFor(keyB) != null }
            player.seek(2_200)
            waitFor(what = "playing after the seek") { engine.state.value.status == EngineStatus.PLAYING }
            assertEquals(cache.localFor(keyA), engine.state.value.source)
            // At the end it goes straight on to the phone's next song, and says so.
            waitFor(what = "the next song") { player.status().trackId == "8" }
            assertEquals("Short Tone", player.nowPlaying.value?.title)
            assertEquals(RemoteState.PLAYING, player.status().state)
            // The phone catches up: the song carries on, not restarted.
            Thread.sleep(500)
            val before = player.status().positionMs
            player.play(PlayRequest(b, 0, playing = true, phoneName = "Pixel 8", autoAdvance = true, followUp = true))
            Thread.sleep(200)
            assertTrue("carried on from $before to ${player.status().positionMs}", player.status().positionMs >= before)
            // Nothing after it: the end is reported to the phone.
            waitFor(what = "the end") { player.status().state == RemoteState.ENDED }

            // Next on the computer goes straight to the phone's next song too.
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8", upNext = listOf(b), autoAdvance = true))
            waitFor(what = "playing again") { player.status().state == RemoteState.PLAYING }
            player.next()
            assertEquals("8", player.status().trackId)
            assertTrue("nothing asked of the phone", player.status().requests.isEmpty())
        } finally {
            engine.stop()
            phoneFiles.close()
            cache.close()
        }
    }

    @Test fun `a broken copy in the cache plays on from the phone and is fetched again`() {
        val phoneFiles = MiniHttpServer(0, "phone-files") { req ->
            if (req.path == "/track/7") HttpResponse.ranged(FileRangeSource(flac), req.header("Range"), "audio/flac", req.header("If-Range"))
            else HttpResponse.text(404, "no")
        }.start()
        val engine = AudioEngine({ CountingSink(realTime = true) })
        val cache = com.harmony.core.remote.cache.MediaCache(
            createTempDir("harmony-cache"),
            { com.harmony.core.remote.cache.CacheLimits(maxBytes = 1L shl 30) },
        )
        val player = PlayerController(engine, cache)
        try {
            val url = "http://127.0.0.1:${phoneFiles.boundPort}/track/7"
            val a = RemoteTrack("7", "Tone Song", "Test Artist", "Test Album", 3_000, url, key = "dev:phone:7")
            player.play(PlayRequest(a, 0, playing = true, phoneName = "Pixel 8"))
            waitFor(what = "the copy") { cache.localFor("dev:phone:7") != null }
            // The copy is damaged on disk (same size, garbage inside).
            val copy = java.io.File(cache.localFor("dev:phone:7")!!)
            copy.writeBytes(ByteArray(copy.length().toInt()) { 0x55 })
            player.seek(500)
            // The bad copy fails to decode: it is dropped and fetched again, and the song plays on
            // (from the phone, or from the new copy when that is already here).
            waitFor(what = "fetched again, whole") {
                cache.localFor("dev:phone:7")?.let { java.io.File(it).readBytes().contentEquals(flac.readBytes()) } == true
            }
            waitFor(what = "playing again") { player.status().state == RemoteState.PLAYING }
            val source = engine.state.value.source
            assertTrue("not the broken copy: $source", source == url || source == cache.localFor("dev:phone:7"))
        } finally {
            engine.stop()
            phoneFiles.close()
            cache.close()
        }
    }

    @Test fun `the computer's own song in the phone's queue plays from its own file`() {
        val engine = AudioEngine({ CountingSink(realTime = true) })
        val cache = com.harmony.core.remote.cache.MediaCache(
            createTempDir("harmony-cache"),
            { com.harmony.core.remote.cache.CacheLimits(maxBytes = 1L shl 30) },
        )
        val player = PlayerController(engine, cache, pcId = "pc-1", localFile = { id -> if (id == "abc") flac else null })
        try {
            // Added to the shared queue from here: the phone names it by this computer's key,
            // and the address it gives leads nowhere (the computer never needs it).
            val ours = RemoteTrack("pc:pc-1:abc", "Tone Song", "Test Artist", "Test Album", 3_000, "http://127.0.0.1:1/media/abc", key = "pc:pc-1:abc")
            val theirs = RemoteTrack("pc:pc-2:abc", "Elsewhere", "", "", 3_000, "http://127.0.0.1:1/media/abc", key = "pc:pc-2:abc")
            player.play(PlayRequest(ours, 0, playing = true, phoneName = "Pixel 8", upNext = listOf(theirs), autoAdvance = true))
            waitFor(what = "playing") { player.status().state == RemoteState.PLAYING }
            assertEquals(flac.absolutePath, engine.state.value.source)
            Thread.sleep(300)
            assertEquals("nothing fetched for our own song", null, cache.localFor("pc:pc-1:abc"))
            // Another computer's song with the same id is not ours.
            assertEquals(0L, cache.usage())
        } finally {
            engine.stop()
            cache.close()
        }
    }

    /**
     * Stage 7, phone to computer, against the real engine over HTTP: the computer
     * gets the song ready paused ahead of the phone; at that point the phone stops
     * and the computer starts. The silence is only the start request and the sound
     * card starting (the song is already decoded), and it carries on from the point.
     */
    @Test fun `a handoff to the computer starts it at once from where the phone stopped`() {
        val phoneFiles = MiniHttpServer(0, "phone-files") { req ->
            if (req.path == "/track/q") HttpResponse.ranged(FileRangeSource(quiet), req.header("Range"), "audio/wav") else HttpResponse.text(404, "no")
        }.start()
        val engine = AudioEngine({ CountingSink(realTime = true) })
        val player = PlayerController(engine)
        val udp = DatagramSocket().use { it.localPort }
        val host = ConnectHost("pc-1", { "Test PC" }, player, emptyMap(), { }, httpPort = 0, discoveryPort = udp)
        host.start()
        try {
            val port = host.state.value.port
            val client = ConnectClient("127.0.0.1", port, session = "s1")
            client.pair(host.state.value.code, "Pixel 8")
            val track = RemoteTrack("q", "Quiet", "Test Artist", "Test Album", 12_000, "http://127.0.0.1:${phoneFiles.boundPort}/track/q")

            // The phone, playing from 2 s.
            val t0 = System.currentTimeMillis()
            var phonePlaying = true
            var phoneStoppedAt = -1L
            var phoneStopPos = -1L
            fun phonePos() = 2_000 + (if (phonePlaying) System.currentTimeMillis() else phoneStoppedAt) - t0
            val phone = object : com.harmony.core.remote.handoff.HandoffPlayer {
                override fun songId() = "q"
                override fun positionMs() = phonePos()
                override fun isPlaying() = phonePlaying
                override fun busy() = false
                override fun prepare(positionMs: Long) = Unit
                override fun readiness() = com.harmony.core.remote.handoff.Readiness.READY
                override fun start() { phonePlaying = true }
                override fun stop() { phoneStopPos = phonePos(); phoneStoppedAt = System.currentTimeMillis(); phonePlaying = false }
                override fun stopped() = !phonePlaying
            }
            var asked = -1L
            var startedAt = -1L
            val pc = object : com.harmony.core.remote.handoff.HandoffPlayer {
                override fun songId() = "q"
                override fun positionMs() = 0L
                override fun isPlaying() = false
                override fun busy() = false
                override fun prepare(positionMs: Long) {
                    asked = positionMs
                    client.play(PlayRequest(track, positionMs, playing = false, phoneName = "Pixel 8"))
                }
                override fun readiness(): com.harmony.core.remote.handoff.Readiness {
                    val s = client.status()
                    return when {
                        s.state == RemoteState.PLAYING -> com.harmony.core.remote.handoff.Readiness.PLAYING.also { if (startedAt < 0) startedAt = System.currentTimeMillis() }
                        s.state == RemoteState.PAUSED && kotlin.math.abs(s.positionMs - asked) < 400 -> com.harmony.core.remote.handoff.Readiness.READY
                        s.state == RemoteState.ERROR -> com.harmony.core.remote.handoff.Readiness.FAILED
                        else -> com.harmony.core.remote.handoff.Readiness.NOT_YET
                    }
                }
                override fun start() { client.control(ControlRequest(ControlAction.PLAY)) }
                override fun stop() { client.control(ControlRequest(ControlAction.PAUSE)) }
                override fun stopped() = true
            }
            val handoff = com.harmony.core.remote.handoff.Handoff(phone, pc, System.currentTimeMillis())
            var result: com.harmony.core.remote.handoff.HandoffResult? = null
            val end = System.currentTimeMillis() + 15_000
            while (result == null && System.currentTimeMillis() < end) {
                result = handoff.tick(System.currentTimeMillis())
                Thread.sleep(20)
            }
            assertTrue("moved: $result", result is com.harmony.core.remote.handoff.HandoffResult.Moved && result.playing)
            val gap = startedAt - phoneStoppedAt
            println("handoff: point ${(result as com.harmony.core.remote.handoff.HandoffResult.Moved).atMs} ms, phone stopped at $phoneStopPos ms, computer playing $gap ms later")
            assertTrue("the computer plays within 250 ms of the phone stopping (seen through /status): $gap ms", gap in 0..250)
            assertTrue("from the point: phone stopped at $phoneStopPos, the computer was ready at ${result.atMs}", kotlin.math.abs(phoneStopPos - result.atMs) <= 60)
            Thread.sleep(300)
            val s = client.status()
            assertEquals(RemoteState.PLAYING, s.state)
            assertTrue("carrying on from the point: ${s.positionMs}", s.positionMs in result.atMs..result.atMs + 700)
        } finally {
            host.close()
            phoneFiles.close()
            engine.stop()
        }
    }

    /** Songs of a constant level ("a" = +8000, "b" = -8000), [ms] long; "slow:" ones take [slowMs] before their first byte. */
    private class LevelDecoder(private val ms: Long, private val slowMs: Long = 0) : com.harmony.desktop.engine.Decoder {
        override fun open(source: String, startMs: Long, sampleRate: Int, channels: Int): com.harmony.desktop.engine.DecodeStream {
            val level: Short = if (source.endsWith("a")) 8000 else -8000
            val frames = ((ms - startMs).coerceAtLeast(0) * sampleRate / 1000).toInt()
            val bytes = ByteArray(frames * channels * 4)
            for (i in bytes.indices step 4) com.harmony.desktop.engine.Pcm32.put(bytes, i, level.toInt() shl 16)
            val slow = source.startsWith("slow:")
            val data = java.io.ByteArrayInputStream(bytes)
            return object : com.harmony.desktop.engine.DecodeStream {
                var first = true
                override val input = object : java.io.InputStream() {
                    override fun read(): Int = throw UnsupportedOperationException()
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (slow && first) { first = false; Thread.sleep(slowMs) }
                        return data.read(b, off, len)
                    }
                }
                override fun finish(): String? = null
                override fun close() {}
            }
        }
    }

    private fun levels(sink: CountingSink): ShortArray {
        val b = as16(synchronized(sink.written) { sink.written.toByteArray() })
        // Left channel only.
        return ShortArray(b.size / 4) { i -> ((b[4 * i + 1].toInt() shl 8) or (b[4 * i].toInt() and 0xFF)).toShort() }
    }

    @Test fun `songs fade into each other over the last seconds when the next one is decoded`() {
        val sink = CountingSink()
        val engine = AudioEngine({ sink }, LevelDecoder(3_000))
        engine.volume = 1f
        engine.crossfadeMs = 1_000
        var next: com.harmony.desktop.engine.Upcoming? = com.harmony.desktop.engine.Upcoming("song-b", 3_000, "B")
        val advanced = Collections.synchronizedList(mutableListOf<Any?>())
        engine.upcoming = { next }
        engine.onAdvanced = { up -> advanced += up.tag; next = null }
        engine.load("song-a", 0, play = true, durationMs = 3_000)
        waitFor(what = "the end") { engine.state.value.status == EngineStatus.ENDED }
        assertEquals(listOf<Any?>("B"), advanced)
        val l = levels(sink)
        // A whole song less the overlap: 3 + 3 - 1 s.
        assertEquals(5.0 * 48_000, l.size.toDouble(), 48_000 * 0.03)
        val fadeStart = 2 * 48_000
        assertEquals("A alone before the fade", 8000.0, l[fadeStart - 4_800].toDouble(), 400.0)
        assertEquals("half way: equal power, A and B cancel", 0.0, l[fadeStart + 24_000].toDouble(), 400.0)
        assertEquals("B alone after it", -8000.0, l[fadeStart + 48_000 + 4_800].toDouble(), 400.0)
        // No step anywhere: the fade glides.
        var worst = 0
        for (i in 1 until l.size) worst = maxOf(worst, kotlin.math.abs(l[i] - l[i - 1]))
        assertTrue("no jump: $worst", worst < 200)
        engine.stop()
    }

    @Test fun `without the next song decoded the songs follow on without a gap instead`() {
        val sink = CountingSink()
        val engine = AudioEngine({ sink }, LevelDecoder(3_000, slowMs = 1_500))
        engine.volume = 1f
        engine.crossfadeMs = 1_000
        var next: com.harmony.desktop.engine.Upcoming? = com.harmony.desktop.engine.Upcoming("slow:song-b", 3_000, "B")
        engine.upcoming = { next }
        engine.onAdvanced = { next = null }
        engine.load("song-a", 0, play = true, durationMs = 3_000)
        waitFor(what = "the end") { engine.state.value.status == EngineStatus.ENDED }
        val l = levels(sink)
        assertEquals("both songs whole, back to back", 6.0 * 48_000, l.size.toDouble(), 48_000 * 0.03)
        assertEquals(8000.0, l[3 * 48_000 - 100].toDouble(), 400.0)
        assertEquals(-8000.0, l[3 * 48_000 + 100].toDouble(), 400.0)
        engine.stop()
    }

    @Test fun `a seek in the middle of a fade carries on from the new song`() {
        val sink = CountingSink(realTime = true)
        val engine = AudioEngine({ sink }, LevelDecoder(3_000))
        engine.crossfadeMs = 1_500
        var next: com.harmony.desktop.engine.Upcoming? = com.harmony.desktop.engine.Upcoming("song-b", 3_000, "B")
        engine.upcoming = { next }
        engine.onAdvanced = { next = null }
        engine.load("song-a", 1_000, play = true, durationMs = 3_000)
        waitFor(what = "the fade") { engine.state.value.source == "song-b" }
        Thread.sleep(300)
        engine.seek(2_000)
        waitFor(what = "playing again") { engine.state.value.status == EngineStatus.PLAYING }
        assertEquals("song-b", engine.state.value.source)
        waitFor(what = "the end") { engine.state.value.status == EngineStatus.ENDED }
        engine.stop()
    }
}

/** The engine's 32-bit output as the 16-bit stream these checks read. */
private fun as16(b: ByteArray): ByteArray = ByteArray(b.size / 2).also { com.harmony.desktop.engine.Pcm32.narrow(b, 0, b.size, 2, it) }
