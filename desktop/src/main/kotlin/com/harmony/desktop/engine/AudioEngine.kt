package com.harmony.desktop.engine

import com.harmony.desktop.dsp.ClaritySettings
import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.PeqBand
import com.harmony.core.model.StudioProcessor
import com.harmony.core.model.StudioWave
import com.harmony.core.model.StudioSession
import com.harmony.desktop.dsp.WindowsClarity
import com.harmony.desktop.dsp.WinampEqDesign
import com.harmony.desktop.dsp.ClarityLayer
import com.harmony.desktop.dsp.WinampFilterBank
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.pow
import kotlin.math.abs
import kotlin.math.tanh

enum class EngineStatus { IDLE, LOADING, PLAYING, PAUSED, ENDED, ERROR }

data class EngineState(
    val status: EngineStatus = EngineStatus.IDLE,
    /** What is loaded: a file path or a URL. */
    val source: String? = null,
    val durationMs: Long = 0,
    val error: String? = null,
)

/** The equalizer as the desktop app sets it: the Winamp bands, tone, Clarity and even volume. */
data class EqConfig(
    val enabled: Boolean = false,
    val winampGainsDb: List<Float> = List(10) { 0f },
    val winampPreampDb: Float = 0f,
    val clarity: Boolean = false,
    val claritySettings: ClaritySettings = ClaritySettings(),
    val bassDb: Float = 0f,
    val trebleDb: Float = 0f,
    /** Stereo width: 1 as recorded, 0 mono, up to 2. */
    val width: Float = 1f,
    /** Even volume: songs come out at a similar loudness. */
    val leveling: Boolean = false,
    /** Sound studio's parametric equalizer: its bands, whether it's on, and its preamp. */
    val peq: List<PeqBand> = emptyList(),
    val peqOn: Boolean = false,
    val peqPreampDb: Float = 0f,
    /** Headroom: the level lowered before the shaping, so boosts never clip (0 or below). */
    val headroomDb: Float = 0f,
    /** Crossfeed for headphones: 0 off, 1 light, 2 medium, 3 strong. */
    val crossfeed: Int = 0,
    val studio: ClarityStudio = ClarityStudio(),
)

/** The song to go straight on to when this one ends; [tag] comes back in [AudioEngine.onAdvanced]. */
data class Upcoming(val source: String, val durationMs: Long, val tag: Any? = null)

/** How the message starts when there is no sound card to play through: no song would play. */
internal const val NO_OUTPUT = "No sound output"

/**
 * Plays one song after another: ffmpeg decodes each (any format, a file or a
 * URL the phone serves) to 32-bit stereo PCM at [sampleRate], which goes through the Winamp
 * equalizer, tone, Clarity and even volume, then to the sound card.
 *
 * The sound card stays open for good. A song or a seek starts a fresh decode
 * in its own thread and throws away what was waiting to be played, so it is
 * heard at once; nothing a button does waits on the decoder or the sound card.
 * Near the end of a song the next one ([upcoming]) is started in the
 * background, and it follows on without a gap.
 *
 * With [crossfadeMs] set, the next song's first seconds are decoded into
 * memory ahead of time, and the two songs fade into each other (equal power)
 * over the last [crossfadeMs] of the first. Only then: a next song whose
 * opening isn't decoded yet (a slow network, a late change of queue) follows
 * on without a gap instead, never with a stall in the middle of a fade.
 */
class AudioEngine(
    private val sinkFactory: () -> PcmSink = { JavaSoundSink() },
    private val decoder: Decoder = FfmpegDecoder(),
    /** The rate everything is played at; a song at another rate is converted once, by ffmpeg. */
    val sampleRate: Int = 48_000,
) {
    val channels = 2
    init { require(channels in 1..2) { "Unsupported channel count: $channels" } }
    // 32-bit samples inside, so a 24-bit file reaches the sound card whole.
    private val frameBytes = 4 * channels

    /** Bit depth the sound card was opened at (24, or 16 when it takes nothing better); null before it opens. */
    val outputBits: Int? get() = sink?.bits

    /** True while the last sound sent out is the decoded file untouched (no shaping, full volume). */
    @Volatile var untouched: Boolean = true
        private set

    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    /** Called on the playback thread when the last song plays to its end. */
    @Volatile var onEnded: () -> Unit = {}

    /** Asked near the end of each song: what follows it, if anything. */
    @Volatile var upcoming: () -> Upcoming? = { null }

    /** Called on the playback thread when playback has gone on to [Upcoming] by itself. */
    @Volatile var onAdvanced: (Upcoming) -> Unit = {}

    /** Called when playback of [source] broke off at [positionMs] (the file vanished, the network dropped). */
    @Volatile var onError: (source: String, positionMs: Long, message: String) -> Unit = { _, _, _ -> }

    @Volatile var volume: Float = 1f
        set(value) { field = value.coerceIn(0f, 1f) }

    /** Notable moments for the log (a crossfade made or skipped). */
    @Volatile var log: (String) -> Unit = {}

    /** How long songs fade into each other, ms (0: none, they follow on without a gap). */
    @Volatile var crossfadeMs: Long = 0
        set(value) { field = value.coerceIn(0, MAX_CROSSFADE_MS) }

    @Volatile var eq: EqConfig = EqConfig()
        set(value) {
            if (value.enabled && value.clarity && !value.studio.classic && studio == null &&
                sampleRate in 8000..384000 && WindowsClarity.available
            ) synchronized(dspLock) {
                if (studio == null) {
                    studio = StudioProcessor(sampleRate, channels, FRAMES_PER_CHUNK).also {
                        it.reference.source = referenceWave
                    }
                }
            }
            field = value
            winamp.setGains(value.winampGainsDb)
            tone.bassDb = value.bassDb
            tone.trebleDb = value.trebleDb
            tone.width = value.width
            parametric.set(value.peq, value.enabled && value.peqOn, value.peqPreampDb, if (value.enabled) value.headroomDb else 0f)
            parametric.crossfeed = if (value.enabled) value.crossfeed else 0
        }

    /** While true the music is heard without any of the sound shaping (Compare). */
    @Volatile var bypass: Boolean = false

    private val lock = Object()
    /** Held while mutating single-threaded DSP stages or clearing [spectrumTap]. */
    private val dspLock = Object()
    /** Held while writing to the sound card, so a flush can't be followed by stale sound. */
    private val writeLock = Object()
    @Volatile private var generation = 0L
    @Volatile private var paused = false
    @Volatile private var sink: PcmSink? = null
    private var current: DecodeStream? = null
    private var preload: Preload? = null

    @Volatile private var basePositionMs = 0L
    /** The sound card's frame count where this song's first frame is played. */
    @Volatile private var trackStartFrame = 0L
    @Volatile private var trackStarted = false
    /** Frames written to the sound card, ever: tags the analyzer's spectra. */
    @Volatile private var writtenTotal = 0L

    // The sound shaping lives across songs, like the phone's.
    private val winamp = WinampFilterBank(sampleRate, channels).also { it.setGains(eq.winampGainsDb); it.settle() }
    private val tone = ToneStage(sampleRate)
    private val parametric = ParametricStage(sampleRate)
    private var clarity: ClarityLayer? = null
    @Volatile private var studio: StudioProcessor? = null
    private var studioFrame = 0L
    // Keep the original integers alongside the lookahead FIFO. Once the
    // transition to Off has settled, a float round-trip would lose the low
    // bits of 32-bit PCM, and buf itself already holds *newer* input.
    private val originalLeft = IntArray(FRAMES_PER_CHUNK + (sampleRate * 0.021).toInt() + 4)
    private val originalRight = IntArray(originalLeft.size)
    private val originalIdle = BooleanArray(originalLeft.size)
    private var tapWrite = 0
    private var tapRead = 0
    private var referenceWave: StudioWave? = null
    @Volatile var referenceStatus: String = ""
        private set
    val referenceEnded: Boolean get() = studio?.reference?.ended == true

    fun setReference(wave: StudioWave?, status: String) = synchronized(dspLock) {
        referenceWave = wave
        studio?.reference?.source = wave
        referenceStatus = status
    }

    fun studioTelemetry(out: FloatArray): Boolean = studio?.poll(out) == true
    private val leveler = Leveler(sampleRate)
    private val spectrumTap = SpectrumTap(sampleRate)
    private var preamp = 1f
    private var shaping = 0f
    private var levelGain = 1f
    private var volumeGain = 1f
    private var volumeInit = false
    private val frameLr = FloatArray(2)

    /** A decode started ahead of time for the song that comes next. */
    private class Preload(val upcoming: Upcoming) {
        @Volatile var stream: DecodeStream? = null
        @Volatile var failed = false
        @Volatile var cancelled = false
        /** Its opening, decoded into memory for a crossfade (null: none asked). */
        @Volatile var head: ByteArray? = null
        @Volatile var headBytes = 0
        /** The whole opening a crossfade needs is decoded. */
        @Volatile var headFull = false
        val ready = CountDownLatch(1)

        fun attach(s: DecodeStream): Boolean = synchronized(this) {
            if (cancelled) return false
            stream = s
            true
        }

        fun take(): DecodeStream? = synchronized(this) {
            if (cancelled) return null
            val s = stream
            stream = null
            s
        }

        fun cancel(): DecodeStream? = synchronized(this) {
            cancelled = true
            val s = stream
            stream = null
            s
        }
    }

    /** A decode with its opening already in memory: that is played first. */
    private class HeadStream(head: ByteArray, length: Int, private val inner: DecodeStream) : DecodeStream {
        override val input: InputStream = java.io.SequenceInputStream(java.io.ByteArrayInputStream(head, 0, length), inner.input)
        override fun finish(): String? = inner.finish()
        override fun close() = inner.close()
    }

    /** A crossfade under way: [next] fades in while the song before fades out. */
    private class Fade(val next: DecodeStream, val totalFrames: Long) {
        var doneFrames = 0L
        /** The song fading out has run out (it is silence from there). */
        var outDone = false
    }

    /** Loads [source] and starts it at [startMs], playing or paused. */
    fun load(source: String, startMs: Long = 0, play: Boolean = true, durationMs: Long = 0) {
        val gen: Long
        val old: DecodeStream?
        val pre: Preload?
        val start = startMs.coerceAtLeast(0)
        synchronized(lock) {
            gen = ++generation
            old = current
            current = null
            synchronized(writeLock) {
                sink?.stop()
                sink?.flush()
            }
            paused = !play
            basePositionMs = start
            trackStarted = false
            synchronized(dspLock) { spectrumTap.clear(); startClarity(start) }
            _state.value = EngineState(EngineStatus.LOADING, source, durationMs)
            pre = preload?.takeIf { it.upcoming.source == source && startMs <= 0 }
            if (pre != null) preload = null
        }
        old?.let(::closeLater)
        Thread({ run(gen, source, start, durationMs, pre) }, "harmony-playback-$gen").apply { isDaemon = true }.start()
    }

    /** Whether it plays, or would once the song has loaded or been brought back. */
    val wantsPlay: Boolean get() = !paused

    fun play() {
        synchronized(lock) {
            val s = _state.value
            when (s.status) {
                EngineStatus.PAUSED, EngineStatus.LOADING -> {
                    paused = false
                    if (trackStarted || s.status == EngineStatus.PAUSED) sink?.start()
                    if (s.status == EngineStatus.PAUSED) _state.value = s.copy(status = EngineStatus.PLAYING)
                }
                EngineStatus.ENDED -> s.source?.let { load(it, 0, true, s.durationMs) }
                else -> {}
            }
        }
    }

    fun pause() {
        synchronized(lock) {
            paused = true
            sink?.stop()
            val s = _state.value
            if (s.status == EngineStatus.PLAYING) _state.value = s.copy(status = EngineStatus.PAUSED)
        }
    }

    fun seek(positionMs: Long) {
        val s = _state.value
        val source = s.source ?: return
        load(source, positionMs, play = !paused && s.status != EngineStatus.ENDED, durationMs = s.durationMs)
    }

    /** Stops and forgets the song; the sound card stays ready. */
    fun stop() {
        val old: DecodeStream?
        val pre: Preload?
        synchronized(lock) {
            generation++
            old = current
            current = null
            pre = preload
            preload = null
            synchronized(writeLock) {
                sink?.stop()
                sink?.flush()
            }
            trackStarted = false
            _state.value = EngineState()
        }
        old?.let(::closeLater)
        pre?.let(::dropLater)
    }

    /** Stops everything and lets go of the sound card (the app is closing). */
    fun shutdown() {
        stop()
        synchronized(dspLock) {
            studio?.close()
            studio = null
            referenceWave = null
        }
        synchronized(lock) {
            sink?.close()
            sink = null
        }
    }

    /**
     * Lets go of the sound card and opens it again (another output was
     * chosen): the song carries on from where it is, through the new one.
     */
    fun reopenOutput() {
        val s = _state.value
        val at = positionMs()
        val playing = s.status == EngineStatus.PLAYING || (s.status == EngineStatus.LOADING && !paused)
        val resume = s.source?.takeIf { s.status == EngineStatus.PLAYING || s.status == EngineStatus.PAUSED || s.status == EngineStatus.LOADING }
        synchronized(lock) {
            if (resume != null) generation++
            synchronized(writeLock) {
                sink?.close()
                sink = null
            }
        }
        if (resume != null) load(resume, at, playing, s.durationMs)
    }

    /** Learned [durationMs] of [source] late (it came without one): used if it's still what plays. */
    fun setDuration(source: String, durationMs: Long) {
        if (durationMs <= 0) return
        synchronized(lock) {
            val s = _state.value
            if (s.source == source && s.durationMs <= 0) _state.value = s.copy(durationMs = durationMs)
        }
    }

    /** Where the song is, in ms. */
    fun positionMs(): Long {
        val s = sink
        if (s == null || !trackStarted) return basePositionMs
        val played = (s.framesPlayed() - trackStartFrame).coerceAtLeast(0)
        val pos = basePositionMs + played * 1000L / sampleRate
        val duration = _state.value.durationMs
        return if (duration > 0) pos.coerceAtMost(duration) else pos
    }

    /** The spectrum of what is being heard now, before and after the sound shaping. */
    fun spectrum(): SpectrumFrame? {
        val s = sink ?: return null
        return spectrumTap.at(writtenTotal - s.queuedFrames())
    }

    /** How much even volume is turning the music up or down now, in dB. */
    val levelingDb: Float get() = leveler.currentGainDb

    // ---- The playback thread -----------------------------------------------------

    private fun run(gen: Long, source: String, startMs: Long, durationMs: Long, pre: Preload?) {
        var stream = pre?.let { awaitPreload(it) } ?: try {
            decoder.open(source, startMs, sampleRate, channels)
        } catch (e: IOException) {
            fail(gen, source, durationMs, e.message ?: "Couldn't start the decoder")
            return
        }
        val out: PcmSink
        synchronized(lock) {
            if (gen != generation) {
                closeLater(stream)
                return
            }
            current = stream
            out = sink ?: try {
                sinkFactory().also { it.open(sampleRate, channels); sink = it }
            } catch (e: Exception) {
                closeLater(stream)
                fail(gen, source, durationMs, "$NO_OUTPUT: ${e.message}")
                return
            }
        }
        val buf = ByteArray(FRAMES_PER_CHUNK * frameBytes)
        val bufNext = ByteArray(FRAMES_PER_CHUNK * frameBytes)
        var src = source
        var duration = durationMs
        var startOffsetMs = startMs
        var decodedFrames = 0L
        var gotAny = false
        var asked = false
        var boundaryPending = true
        var fade: Fade? = null
        var fadeTried = false
        try {
            while (true) {
                val f = fade
                if (f != null) {
                    // Both songs at once: the next one sets the pace; the one before is silence once it runs out.
                    val nb = readFully(f.next.input, bufNext)
                    if (gen != generation) return
                    val na = if (f.outDone) 0 else readFully(stream.input, buf)
                    if (!f.outDone && na < nb) {
                        f.outDone = true
                        closeLater(stream)
                    }
                    if (nb <= 0) {
                        // The next song is shorter than the fade: it carries on alone from here (and ends).
                        if (!f.outDone) closeLater(stream)
                        stream = f.next
                        fade = null
                        synchronized(lock) { if (gen == generation) current = stream }
                        continue
                    }
                    val frames = nb / frameBytes
                    mix(buf, na / frameBytes, bufNext, frames, f)
                    val ready = process(gen, bufNext, frames)
                    if (ready < 0 || !writeAll(gen, out, bufNext, ready * frameBytes)) return
                    decodedFrames += frames
                    f.doneFrames += frames
                    if (f.doneFrames >= f.totalFrames) {
                        if (!f.outDone) closeLater(stream)
                        stream = f.next
                        fade = null
                        synchronized(lock) { if (gen == generation) current = stream }
                    }
                    val decodedMs = decodedFrames * 1000L / sampleRate
                    if (!asked && duration > 0 && decodedMs >= duration - PRELOAD_AHEAD_MS) {
                        asked = true
                        startPreload(upcoming())
                    }
                    continue
                }
                val n = readFully(stream.input, buf)
                if (gen != generation) return
                if (n <= 0) {
                    val error = stream.finish()
                    if (!gotAny && error != null) {
                        fail(gen, src, duration, error)
                        return
                    }
                    // Ended well before its end: the stream broke (the phone's Wi-Fi dropped,
                    // say), it didn't finish. Over the network even a quiet stop counts.
                    val reachedMs = startOffsetMs + decodedFrames * 1000L / sampleRate
                    val remote = src.startsWith("http://") || src.startsWith("https://")
                    if (duration > 0 && reachedMs < duration - CUT_SHORT_MS && (error != null || remote)) {
                        fail(gen, src, duration, error ?: "The song stopped coming")
                        return
                    }
                    if (!drainClarity(gen, out, buf)) return
                    // Straight on to the next song, if there is one.
                    val next = nextStream(gen)
                    if (next != null) {
                        val (up, nextStream) = next
                        synchronized(lock) {
                            if (gen != generation) {
                                closeLater(nextStream)
                                return
                            }
                            current = nextStream
                            src = up.source
                            duration = up.durationMs
                            synchronized(dspLock) { startClarity(0) }
                            // Its first frame is heard once the old song's tail has played out.
                            basePositionMs = 0
                            trackStartFrame = out.framesPlayed() + out.queuedFrames()
                            _state.value = EngineState(if (paused) EngineStatus.PAUSED else EngineStatus.PLAYING, src, duration)
                        }
                        closeLater(stream)
                        stream = nextStream
                        startOffsetMs = 0
                        decodedFrames = 0
                        gotAny = false
                        asked = false
                        fadeTried = false
                        onAdvanced(up)
                        continue
                    }
                    // The very end: let the sound card play out what it has (giving up if it stops counting).
                    var lastPlayed = out.framesPlayed()
                    var stuckSince = System.nanoTime()
                    while (gen == generation && out.queuedFrames() > 0) {
                        Thread.sleep(10)
                        val now = out.framesPlayed()
                        if (now != lastPlayed || paused) {
                            lastPlayed = now
                            stuckSince = System.nanoTime()
                        } else if (System.nanoTime() - stuckSince > 1_000_000_000L) {
                            break
                        }
                    }
                    synchronized(lock) {
                        if (gen != generation) return
                        _state.value = EngineState(EngineStatus.ENDED, src, duration)
                    }
                    onEnded()
                    return
                }
                gotAny = true
                // A length learned while playing (see setDuration).
                if (duration <= 0) _state.value.takeIf { it.source == src }?.let { duration = it.durationMs }
                val frames = n / frameBytes
                val readyFrames = process(gen, buf, frames)
                if (readyFrames < 0) return
                if (boundaryPending) {
                    synchronized(lock) {
                        if (gen != generation) return
                        // A seek or a new song: the sound card was emptied, so this is heard next.
                        trackStartFrame = out.framesPlayed() + out.queuedFrames()
                        trackStarted = true
                        if (!paused) out.start()
                        // A length set since the read above (setDuration takes this lock) is kept, not overwritten with 0.
                        if (duration <= 0) _state.value.takeIf { it.source == src }?.let { duration = it.durationMs }
                        _state.value = EngineState(if (paused) EngineStatus.PAUSED else EngineStatus.PLAYING, src, duration)
                    }
                    boundaryPending = false
                }
                if (!writeAll(gen, out, buf, readyFrames * frameBytes)) return
                decodedFrames += frames
                val decodedMs = startOffsetMs + decodedFrames * 1000L / sampleRate
                if (!asked && duration > 0 && decodedMs >= duration - PRELOAD_AHEAD_MS) {
                    asked = true
                    startPreload(upcoming())
                }
                // The last seconds: fade into the next song if its opening is decoded and waiting.
                val fadeMs = crossfadeMs
                if (fadeMs > 0 && !fadeTried && duration > 0 && decodedMs >= duration - fadeMs) {
                    fadeTried = true
                    val ready = readyForFade(gen, fadeMs)
                    if (ready != null) {
                        val (up, next) = ready
                        val left = (duration - decodedMs).coerceIn(1, fadeMs)
                        fade = Fade(next, left * sampleRate / 1000)
                        log("crossfade: $left ms into the next song")
                        synchronized(lock) {
                            if (gen != generation) {
                                closeLater(next)
                                return
                            }
                            src = up.source
                            duration = up.durationMs
                            // Previously buffered frames still belong to the outgoing song.
                            basePositionMs = 0
                            trackStartFrame = out.framesPlayed() + out.queuedFrames() + synchronized(dspLock) {
                                startClarity(0, overlap = true)
                                studio?.pending ?: 0
                            }
                            _state.value = EngineState(if (paused) EngineStatus.PAUSED else EngineStatus.PLAYING, src, duration)
                        }
                        startOffsetMs = 0
                        decodedFrames = 0
                        asked = false
                        fadeTried = false
                        onAdvanced(up)
                    }
                }
            }
        } catch (e: Exception) {
            if (gen == generation) fail(gen, src, duration, e.message ?: "Playback stopped")
        } finally {
            // Stopped or replaced mid-fade: the song fading in goes too.
            fade?.let { if (gen != generation) closeLater(it.next) }
        }
    }

    /**
     * Mixes [frames] of the song fading in ([into], replaced by the mix) with
     * [outFrames] of the one fading out ([from]; silence after them), along
     * equal-power curves, so the loudness holds through the fade.
     */
    private fun mix(from: ByteArray, outFrames: Int, into: ByteArray, frames: Int, f: Fade) {
        var i = 0
        for (fr in 0 until frames) {
            val x = ((f.doneFrames + fr).toDouble() / f.totalFrames).coerceIn(0.0, 1.0)
            val gOut = kotlin.math.cos(x * Math.PI / 2).toFloat()
            val gIn = kotlin.math.sin(x * Math.PI / 2).toFloat()
            for (ch in 0 until channels) {
                val b = Pcm32.get(into, i).toDouble()
                val a = if (fr < outFrames) Pcm32.get(from, i).toDouble() else 0.0
                Pcm32.put(into, i, (a * gOut + b * gIn).toLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
                i += 4
            }
        }
    }

    /**
     * The next song for a crossfade of [fadeMs], only if its opening is
     * decoded and waiting in memory; otherwise null (it follows on without a
     * gap at the end, as usual). Never waits.
     */
    private fun readyForFade(gen: Long, fadeMs: Long): Pair<Upcoming, DecodeStream>? {
        val want = upcoming() ?: return null
        synchronized(lock) {
            if (gen != generation) return null
            val p = preload
            if (p == null || p.upcoming.source != want.source || p.ready.count > 0 || p.failed || !p.headFull) {
                log("crossfade: the next song isn't decoded yet, it follows on without a gap instead")
                return null
            }
            // A song shorter than twice the fade is better left to follow on.
            if (want.durationMs in 1 until fadeMs * 2) return null
            val stream = p.take() ?: return null
            val head = p.head ?: run { closeLater(stream); return null }
            preload = null
            return want to HeadStream(head, p.headBytes, stream)
        }
    }

    /**
     * Writes only what fits, a piece at a time, checking each time that this
     * decode is still the one wanted; while paused the sound card is full and
     * this just waits.
     */
    private fun writeAll(gen: Long, out: PcmSink, buf: ByteArray, len: Int): Boolean {
        var off = 0
        var waited = 0L
        var played = -1L
        while (off < len) {
            if (gen != generation) return false
            val room = out.available().let { it - it % frameBytes }
            if (room <= 0) {
                val from = System.nanoTime()
                Thread.sleep(WAIT_MS)
                // A sound card that neither takes nor plays anything is gone (unplugged, or lost in the computer's sleep).
                val now = out.framesPlayed()
                if (paused || now != played) {
                    if (played >= 0 && now != played) reopened = false
                    played = now
                    waited = 0
                } else {
                    // By the clock: Windows can sleep four times longer than asked. At most a little each time, so the computer's own sleep isn't counted.
                    waited += ((System.nanoTime() - from) / 1_000_000).coerceIn(WAIT_MS, 50)
                    if (waited >= DEAD_OUTPUT_MS) {
                        outputDied(gen)
                        return false
                    }
                }
                continue
            }
            val n = minOf(room, len - off)
            synchronized(writeLock) {
                if (gen != generation) return false
                out.write(buf, off, n)
                writtenTotal += n / frameBytes
            }
            off += n
        }
        return true
    }

    /** The output opened again once and still silent: said so, instead of trying for ever. */
    @Volatile private var reopened = false

    private fun outputDied(gen: Long) {
        val s = _state.value
        if (reopened) {
            reopened = false
            return fail(gen, s.source ?: return, s.durationMs, "$NO_OUTPUT: it stopped answering")
        }
        reopened = true
        log("the sound output stopped answering: opening it again")
        synchronized(lock) { if (gen != generation) return }
        reopenOutput()
    }

    // ---- What comes next ------------------------------------------------------------

    /** Starts decoding [up] in the background, unless it already is. */
    private fun startPreload(up: Upcoming?) {
        if (up == null) return
        val p: Preload
        synchronized(lock) {
            if (preload?.upcoming?.source == up.source) return
            preload?.let(::dropLater)
            p = Preload(up)
            preload = p
        }
        val fadeMs = crossfadeMs
        Thread({
            try {
                if (p.cancelled) return@Thread
                val stream = decoder.open(up.source, 0, sampleRate, channels)
                if (!p.attach(stream)) {
                    runCatching { stream.close() }
                    return@Thread
                }
                if (fadeMs > 0) {
                    // The opening a crossfade needs, decoded now: the fade never waits on the decoder or the network.
                    val bytes = ((fadeMs + HEAD_SLACK_MS) * sampleRate / 1000).toInt() * frameBytes
                    val head = ByteArray(bytes)
                    val got = readFully(stream.input, head)
                    if (p.cancelled) return@Thread
                    p.head = head
                    p.headBytes = got
                    p.headFull = got == bytes
                }
            } catch (_: Exception) {
                p.failed = true
                p.cancel()?.let { runCatching { it.close() } }
            } finally {
                if (p.cancelled) {
                    p.cancel()?.let { runCatching { it.close() } }
                }
                p.ready.countDown()
            }
        }, "harmony-preload").apply { isDaemon = true }.start()
    }

    /** At the end of a song: the next one's decode, if there is a next one. */
    private fun nextStream(gen: Long): Pair<Upcoming, DecodeStream>? {
        // Asked again: shuffle, repeat or the queue may have changed since.
        val want = upcoming() ?: run {
            synchronized(lock) { preload?.let(::dropLater); preload = null }
            return null
        }
        val p = synchronized(lock) {
            if (gen != generation) return null
            val have = preload?.takeIf { it.upcoming.source == want.source }
            if (have == null) preload?.let(::dropLater)
            preload = null
            have
        }
        val stream = p?.let(::awaitPreload) ?: runCatching { decoder.open(want.source, 0, sampleRate, channels) }.getOrNull()
        return stream?.let { want to it }
    }

    private fun awaitPreload(p: Preload): DecodeStream? {
        if (!p.ready.await(PRELOAD_WAIT_S, TimeUnit.SECONDS)) {
            p.cancel()?.let(::closeLater)
            return null
        }
        if (p.failed) {
            p.cancel()?.let(::closeLater)
            return null
        }
        val stream = p.take() ?: return null
        // An opening decoded for a crossfade that didn't happen is played first.
        val head = p.head
        return if (head != null && p.headBytes > 0) HeadStream(head, p.headBytes, stream) else stream
    }

    private fun dropLater(p: Preload) {
        p.cancel()?.let(::closeLater)
    }

    private fun closeLater(stream: DecodeStream) {
        Thread({ runCatching { stream.close() } }, "harmony-decode-close").apply { isDaemon = true }.start()
    }

    private fun fail(gen: Long, source: String, durationMs: Long, message: String) {
        val at: Long
        synchronized(lock) {
            if (gen != generation) return
            at = positionMs()
            _state.value = EngineState(EngineStatus.ERROR, source, durationMs, message)
        }
        onError(source, at, message)
    }

    // ---- The sound shaping ----------------------------------------------------------

    /** Two passes allow one JNI call per buffer, after tone and before
     * leveling. The returned count, not the decode count, clocks the sink. */
    private fun process(gen: Long, buf: ByteArray, frames: Int): Int = synchronized(dspLock) {
        if (gen != generation) return -1
        val cfg = eq
        val on = cfg.enabled && !bypass
        val targetPreamp = if (on) 10f.pow(cfg.winampPreampDb.coerceIn(-WinampEqDesign.MAX_DB, WinampEqDesign.MAX_DB) / 20f) else 1f
        val cl = if (on && cfg.clarity && cfg.studio.classic && !StudioSession.bypassed) {
            (clarity ?: ClarityLayer(sampleRate, channels).also { clarity = it }).also { it.settings = cfg.claritySettings }
        } else {
            if (!cfg.clarity || !cfg.studio.classic) clarity = null
            null
        }
        val wanted = on && cfg.clarity && !cfg.studio.classic
        val stage = studio?.takeIf { wanted || it.latency > 0 }
        if (stage != null && stage.latency == 0) stage.startFrame(studioFrame)
        val targetShaping = if (on) 1f else 0f
        val paramActive = !bypass
        val paramIdle = parametric.idle(paramActive)
        val toneIdle = tone.idle(on)
        val level = on && cfg.leveling
        val targetGain = volume * volume
        if (!volumeInit) {
            volumeGain = targetGain
            volumeInit = true
        }
        var allUntouched = true
        for (f in 0 until frames) {
            val i = f * frameBytes
            winamp.glide(EASE)
            preamp += (targetPreamp - preamp) * EASE
            shaping += (targetShaping - shaping) * EASE
            var monoIn = 0f
            for (ch in 0 until channels) {
                frameLr[ch] = Pcm32.get(buf, i + ch * 4) / FULL_SCALE
                monoIn += frameLr[ch]
            }
            for (ch in 0 until channels) {
                val x = frameLr[ch]
                val shaped = winamp.process(x, ch) * preamp
                frameLr[ch] = if (shaping >= 0.9999f) shaped else x + (shaped - x) * shaping
            }
            if (!paramIdle) parametric.process(frameLr, paramActive)
            if (!toneIdle) tone.process(frameLr, on)
            if (cl != null) {
                var m = 0f
                for (ch in 0 until channels) {
                    m += frameLr[ch]
                    frameLr[ch] = cl.process(frameLr[ch], ch)
                }
                cl.analyze(m / channels)
            }
            val idle = shaping < IDLE && abs(preamp - 1f) < IDLE && paramIdle && toneIdle && cl == null
            if (stage != null) {
                for (ch in 0 until channels) stage.pcm.putFloat(i + ch * 4, frameLr[ch])
                originalLeft[tapWrite] = Pcm32.get(buf, i)
                originalRight[tapWrite] = if (channels > 1) Pcm32.get(buf, i + 4) else 0
                originalIdle[tapWrite] = idle && !wanted
                tapWrite = (tapWrite + 1) % originalLeft.size
            } else {
                if (!post(buf, f, monoIn / channels, level, targetGain, idle)) allUntouched = false
            }
        }
        studioFrame += frames
        if (stage != null) {
            val count = stage.process(frames, cfg.studio, wanted, StudioSession.bypassed)
            postStudio(stage, buf, count, level, targetGain)
            count
        } else {
            untouched = allUntouched
            frames
        }
    }

    private fun post(buf: ByteArray, frame: Int, mono: Float, level: Boolean, targetGain: Float, idle: Boolean): Boolean {
        volumeGain += (targetGain - volumeGain) * EASE
        val targetLevel = if (level) leveler.next((frameLr[0] + frameLr[1]) * 0.5f) else 1f
        levelGain += (targetLevel - levelGain) * EASE
        val same = idle && abs(levelGain - 1f) < IDLE && volumeGain > 1f - IDLE
        var monoOut = 0f
        for (ch in 0 until channels) {
            val x = frameLr[ch] * levelGain
            monoOut += x
            if (!same) Pcm32.put(buf, frame * frameBytes + ch * 4,
                (softLimit(x * volumeGain) * FULL_SCALE.toDouble()).toLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
        }
        spectrumTap.push(mono, monoOut / channels, writtenTotal + frame)
        return same
    }

    private fun postStudio(stage: StudioProcessor, buf: ByteArray, frames: Int, level: Boolean, targetGain: Float) {
        var allUntouched = frames > 0
        for (i in 0 until frames) {
            for (ch in 0 until channels) frameLr[ch] = stage.pcm.getFloat(i * frameBytes + ch * 4)
            val l = originalLeft[tapRead]
            val r = originalRight[tapRead]
            val matchRight = channels < 2 || frameLr[1] == r / FULL_SCALE
            val idle = originalIdle[tapRead] && frameLr[0] == l / FULL_SCALE && matchRight
            val mono = if (channels > 1) (l / FULL_SCALE + r / FULL_SCALE) * 0.5f else l / FULL_SCALE
            if (post(buf, i, mono, level, targetGain, idle)) {
                Pcm32.put(buf, i * frameBytes, l)
                if (channels > 1) Pcm32.put(buf, i * frameBytes + 4, r)
            } else allUntouched = false
            tapRead = (tapRead + 1) % originalLeft.size
        }
        untouched = allUntouched
    }

    private fun startClarity(ms: Long, overlap: Boolean = false) {
        clarity = null
        studioFrame = ms * sampleRate / 1000
        if (!overlap) { tapRead = 0; tapWrite = 0 }
        studio?.startFrame(studioFrame, overlap)
    }

    private fun drainClarity(gen: Long, out: PcmSink, buf: ByteArray): Boolean {
        while (true) {
            val n = synchronized(dspLock) {
                if (gen != generation) return false
                val stage = studio ?: return true
                val count = stage.drain()
                if (count == 0) return true
                postStudio(stage, buf, count, eq.enabled && eq.leveling && !bypass, volume * volume)
                count
            }
            if (!writeAll(gen, out, buf, n * frameBytes)) return false
        }
    }

    private fun softLimit(x: Float): Float {
        val a = if (x >= 0f) x else -x
        if (a <= KNEE) return x
        val shaped = KNEE + (1f - KNEE) * tanh((a - KNEE) / (1f - KNEE))
        return if (x >= 0f) shaped else -shaped
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var read = 0
        while (read < buf.size) {
            val n = input.read(buf, read, buf.size - read)
            if (n < 0) break
            read += n
        }
        // Whole frames only.
        return read - read % frameBytes
    }

    private companion object {
        const val FRAMES_PER_CHUNK = 1_024
        const val FULL_SCALE = 2_147_483_648f
        /** Closer than this to "no change" counts as none. */
        const val IDLE = 1e-4f
        const val EASE = 0.002f
        const val KNEE = 0.92f
        const val WAIT_MS = 4L
        /** A full sound card that plays nothing for this long is gone. */
        const val DEAD_OUTPUT_MS = 2_500L
        /** The next song starts decoding this long before the current one ends. */
        const val PRELOAD_AHEAD_MS = 20_000L
        const val PRELOAD_WAIT_S = 6L
        /** A song stopping this much before its end has broken off. */
        const val CUT_SHORT_MS = 3_000L
        const val MAX_CROSSFADE_MS = 12_000L
        /** Decoded beyond the fade, so the song fading in never waits as the fade ends. */
        const val HEAD_SLACK_MS = 1_000L
    }
}
