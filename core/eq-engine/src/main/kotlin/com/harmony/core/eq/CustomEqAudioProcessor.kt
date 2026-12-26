package com.harmony.core.eq

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.harmony.core.model.ClarityStudio
import com.harmony.core.model.StudioMode
import com.harmony.core.model.StudioFeed
import com.harmony.core.model.StudioSession
import com.harmony.core.model.StudioWave
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * Media3 [androidx.media3.common.audio.AudioProcessor] running Harmony's
 * native float equalizer chain (see MobileEqEngine.h).
 *
 * Takes 16-bit, packed 24-bit, 32-bit integer or float PCM at any rate from
 * 8 kHz to 384 kHz and 1 to 8 channels, and always outputs
 * [C.ENCODING_PCM_FLOAT] at the same rate and channel count: no resampling,
 * and no requantisation after the EQ.
 *
 * Where to put it. In Media3 1.5 [androidx.media3.exoplayer.audio.DefaultAudioSink]
 * either skips custom processors entirely (float output enabled) or converts
 * every input to 16-bit before them (float output disabled), which throws away
 * 24-bit detail before the EQ ever sees it. For hi-res, run this processor
 * through [HiResEqAudioSink], which applies it ahead of a float-output sink.
 * In a plain DefaultAudioSink chain it still works, on 16-bit input.
 *
 * Threads. The audio thread drives the [AudioProcessor] methods. The setters
 * and [pollSpectrum] may be called from any thread (one thread for
 * [pollSpectrum]): they only store atomics in the engine and never block audio.
 *
 * Latency. The limiter looks 2 ms ahead. The engine keeps output sample-aligned
 * with input (it holds those frames back after a flush and releases them at the
 * end of the stream), so nothing is inserted or lost and gapless playback stays
 * gapless.
 *
 * Call [release] when the player is released; the native engine lives until then.
 */
@UnstableApi
class CustomEqAudioProcessor : BaseAudioProcessor() {

    // High bit marks release started/completed; lower 63 bits track active JNI calls
    // so release() waits for in-flight native calls to drain before nativeDestroy().
    private val handleGate = AtomicLong(0L)
    @Volatile private var handle: Long = MobileEqNative.nativeCreate()

    /**
     * Bit-perfect USB mode (see [AudioOutputMonitor.setBitPerfectUsbMode]): the
     * processor becomes inactive and PCM passes untouched. It takes effect at
     * the next configuration, so re-prepare playback (or move to the next
     * track) after changing it.
     */
    @Volatile
    var bitPerfectPassthrough: Boolean = false

    /** The Pro equalizer; [HiResEqAudioSink] runs it just before this processor. */
    val parametric = ParametricAudioProcessor()

    private var formatCode = 0
    @Volatile private var configuredRate = 0
    private var configuredChannels = 0
    private var tailWritten = false
    private var heapInputCopy: ByteBuffer = EMPTY_DIRECT

    private class Requested(val config: ClarityStudio, val on: Boolean)
    @Volatile private var requested = Requested(ClarityStudio(), false)
    private var applied: Requested? = null
    private var session = false
    private var peakSequence = -1
    private val controls = FloatArray(ClarityStudio.PATCH)
    private val boundaryState = FloatArray(ClarityStudio.READOUT)
    private val reference = StudioFeed(4096)

    fun setStudio(studio: ClarityStudio, enabled: Boolean) {
        requested = Requested(studio.safe(), enabled)
    }

    fun setReference(wave: StudioWave?) { reference.source = wave }
    val referenceEnded get() = reference.ended
    fun studioTelemetry(out: FloatArray): Boolean =
        withHandle(false) { MobileEqNative.nativeReadStudio(it, out) }

    internal fun alignReference(timeUs: Long) = reference.seek(timeUs, configuredRate)

    /** A same-rate gapless transition normally keeps the filters and FIFO.
     * Drain first if the next item requires a different Studio configuration. */
    internal fun studioNeedsRestart(): Boolean {
        if (!studioTelemetry(boundaryState) || boundaryState[2] == 0f) return false
        val next = requested
        return !next.on || next.config.classic ||
            next.config.mode.ordinal != boundaryState[3].toInt() ||
            (next.config.mode == StudioMode.Standard && next.config.realtime.ordinal != boundaryState[4].toInt())
    }

    // Called on the processing thread. Both crossfade engines observe the
    // same volatile session command without writing it into their presets.
    private fun applyStudio(engine: Long): Requested {
        val target = requested
        val bypassed = StudioSession.bypassed
        val seq = StudioSession.clearPeaks.get()
        if (target !== applied || session != bypassed || peakSequence != seq) {
            target.config.patch(controls, target.on, session = bypassed, clear = seq)
            MobileEqNative.nativeSetStudio(engine, controls)
            applied = target
            session = bypassed
            peakSequence = seq
        }
        return target
    }

    /** A trailing partial frame, completed by the next buffer (8 channels of 32-bit at most). */
    private val carry = ByteArray(MAX_CHANNELS * 4)
    private var carryLength = 0

    /** Frames since the last flush, to place diagnostics on the timeline. */
    private var framesIn = 0L
    private var lastHealCount = 0
    private var lastSanitizedSamples = 0

    // ---- Controls ------------------------------------------------------------------------

    /** Gain of one band, -12..+12 dB. Bands: 31, 62, 125, 250, 500 Hz, 1, 2, 4, 8, 16 kHz. */
    fun setBandGain(band: Int, gainDb: Float) =
        withHandleUnit { MobileEqNative.nativeSetBandGain(it, band, gainDb) }

    /** All ten band gains at once (dB, -12..+12). */
    fun setBandGains(gainsDb: FloatArray) {
        require(gainsDb.size >= BAND_COUNT) { "Expected $BAND_COUNT gains" }
        withHandleUnit { MobileEqNative.nativeSetBandGains(it, gainsDb) }
    }

    /** EQ on, or flat. The high-pass, saturator and limiter protect the output either way. */
    fun setEqEnabled(enabled: Boolean) =
        withHandleUnit { MobileEqNative.nativeSetEqEnabled(it, enabled) }

    /**
     * Auto: live spectral auto-calibration. The engine's analysis bank measures
     * the music's balance as it plays (about 1.2 s) against the output's target
     * curve, and live offsets of up to ±4.5 dB lift thin sub-bass and air and
     * take out mud and harshness, on top of the sliders. Never from tags.
     */
    fun setAutoMode(enabled: Boolean) =
        withHandleUnit { MobileEqNative.nativeSetAutoMode(it, enabled) }

    /** A manual preamp on top of the live automatic headroom, -24..+12 dB. */
    fun setPreampDb(preampDb: Float) =
        withHandleUnit { MobileEqNative.nativeSetUserPreamp(it, preampDb) }

    /**
     * Loudness levelling for the track (ReplayGain), -30..+15 dB. Applies with
     * the EQ off too; the limiter keeps a lift from clipping.
     */
    fun setLevelGainDb(gainDb: Float) =
        withHandleUnit { MobileEqNative.nativeSetLevelGain(it, gainDb) }

    /** Where the sound goes; [AudioOutputMonitor] calls this on every routing change. */
    fun setOutputDeviceType(device: OutputDeviceType) =
        withHandleUnit { MobileEqNative.nativeSetOutputDeviceType(it, device.engineCode) }

    /** Stop feeding the spectrum analyzer while nothing shows it. */
    fun setAnalyzerEnabled(enabled: Boolean) =
        withHandleUnit { MobileEqNative.nativeSetAnalyzerEnabled(it, enabled) }

    /** 8..64 logarithmic bars between 20 Hz and 20 kHz. */
    fun setSpectrumBarCount(bars: Int) =
        withHandleUnit { MobileEqNative.nativeSetSpectrumBarCount(it, bars) }

    /**
     * The one call a 60 fps UI makes, garbage-free: fills [effectiveGains]
     * (10: the sliders plus Auto's live offsets, ducking included), [bars] and
     * [peaks] (32: the FFT, 0..1, ballistics applied); any may be null.
     * Returns the live automatic preamp in dB (headroom, Bluetooth pad and
     * the listener's preamp). Never blocks the audio thread.
     */
    fun pollDspTelemetry(effectiveGains: FloatArray?, bars: FloatArray?, peaks: FloatArray?): Float =
        withHandle(0f) { MobileEqNative.nativePollDspTelemetry(it, effectiveGains, bars, peaks) }

    /**
     * Clarity Live: 24 perceptual bands that each set themselves, live, from
     * what the music sounds like at that moment: what is covered up by louder
     * sounds nearby comes forward, what pushes forward (a resonance, harshness,
     * boom) is held back, and the loudness stays where it was. Runs while the
     * EQ is on, in place of Auto's live offsets; the sliders still apply on top.
     * [intensity] 0..1 (0.5 is the default), [balance] -1 (hold back more) .. +1
     * (bring out more). Adds no latency.
     */
    fun setClarity(enabled: Boolean, intensity: Float, balance: Float) =
        withHandleUnit { MobileEqNative.nativeSetClarity(it, enabled, intensity, balance) }

    /** A new song starts on this engine: Clarity forgets the last one's balance. */
    fun clarityNewTrack() =
        withHandleUnit { MobileEqNative.nativeClarityNewTrack(it) }

    /**
     * Clarity's live view, garbage-free: per band (24, ERB-spaced from 40 Hz to 16 kHz: EqClarity.CENTERS_HZ)
     * the response it applies, the music's ear-weighted level and the masking
     * threshold, dB, into the arrays given (any may be null). Returns the level
     * match in dB, NaN while Clarity is off and flat.
     */
    fun clarityTelemetry(response: FloatArray?, levels: FloatArray?, masks: FloatArray?): Float =
        withHandle(Float.NaN) { MobileEqNative.nativeClarityTelemetry(it, response, levels, masks) }

    /** Auto's live offset for each band right now, dB, into [out] (10 long). */
    fun liveAutoOffsets(out: FloatArray) =
        withHandleUnit { MobileEqNative.nativeLiveAutoOffsets(it, out) }

    /** How far the harshness tamer is pulling the 4/8 kHz boost down right now, in dB. */
    fun currentHarshDuckDb(): Float =
        withHandle(0f) { MobileEqNative.nativeHarshDuckDb(it) }

    /** Whether Auto's tonal adaptation is frozen (the music is below -42 dBFS). */
    fun tonalFrozen(): Boolean =
        withHandle(false) { MobileEqNative.nativeTonalFrozen(it) }

    /** The rate the engine runs at (the source's own; 0 before the first track). */
    val sampleRate: Int get() = configuredRate

    /**
     * The spectrum alone: fills [bars] and [peaks] (allocate both once, at least
     * the bar count long) with 0..1 heights, ballistics already applied, and
     * returns the number of bars. Garbage-free; never blocks the audio thread.
     */
    fun pollSpectrum(bars: FloatArray, peaks: FloatArray?): Int =
        withHandle(0) { MobileEqNative.nativePollSpectrum(it, bars, peaks) }

    /** The whole preamp being applied, in dB: live headroom, Bluetooth pad, the listener's and ReplayGain. */
    fun currentPreampDb(): Float =
        withHandle(0f) { MobileEqNative.nativeTargetPreampDb(it) }

    /** How far the dynamic bass is pulling the 31/62 Hz boost down right now, in dB. */
    fun currentBassDuckDb(): Float =
        withHandle(0f) { MobileEqNative.nativeBassDuckDb(it) }

    /** Frees the native engine. Call once the player is released; the processor is unusable after. */
    fun release() {
        while (true) {
            val state = handleGate.get()
            if ((state and RELEASED_BIT) != 0L) return
            if (handleGate.compareAndSet(state, state or RELEASED_BIT)) break
        }
        while ((handleGate.get() and ACTIVE_MASK) != 0L) {
            Thread.yield()
        }
        val engine = handle
        handle = 0L
        if (engine != 0L) MobileEqNative.nativeDestroy(engine)
    }

    // ---- AudioProcessor ------------------------------------------------------------------

    /** Whether this processor can take [format] (before bit-perfect mode is considered). */
    fun supports(format: AudioFormat): Boolean =
        engineFormatOf(format.encoding) != 0 &&
            format.channelCount in 1..MAX_CHANNELS &&
            format.sampleRate in MIN_SAMPLE_RATE..MAX_SAMPLE_RATE

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (!supports(inputAudioFormat)) throw UnhandledAudioFormatException(inputAudioFormat)
        // Bit-perfect: stay out of the way, and the original PCM reaches the DAC.
        if (bitPerfectPassthrough) return AudioFormat.NOT_SET
        return AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT)
    }

    override fun onFlush() {
        // A flush follows every configure() (it activates the new format) and
        // every seek, so this is where configure()'s new format reaches the
        // engine: a new rate goes through nativeSetSampleRate, which rebuilds
        // every coefficient, time constant, lookahead and FFT bin map; a new
        // channel count reconfigures it; the same format only clears state.
        if (!isActive) return
        val format = inputAudioFormat
        withHandleUnit { applyStudio(it) }
        formatCode = engineFormatOf(format.encoding)
        if (format.channelCount != configuredChannels) {
            withHandleUnit { engine ->
                check(MobileEqNative.nativeConfigure(engine, format.sampleRate, format.channelCount)) {
                    "MobileEqEngine rejected $format"
                }
                configuredRate = format.sampleRate
                configuredChannels = format.channelCount
            }
        } else if (format.sampleRate != configuredRate) {
            // A USB DAC moving to 96 or 192 kHz, or the next file at its own rate.
            withHandleUnit { engine ->
                check(MobileEqNative.nativeSetSampleRate(engine, format.sampleRate)) {
                    "MobileEqEngine rejected $format"
                }
                configuredRate = format.sampleRate
                configuredChannels = format.channelCount
            }
        } else {
            withHandleUnit { engine ->
                MobileEqNative.nativeReset(engine)
            }
        }
        tailWritten = false
        reference.seek(0, configuredRate)
        carryLength = 0  // a partial frame from before a seek belongs nowhere
        framesIn = 0
    }

    /**
     * Takes ALL of [inputBuffer], every time: its position always reaches its
     * limit. This matters more than anything else here. A processor that
     * leaves bytes behind is offered the same buffer again; if it can never
     * take them (less than one frame, which it used to skip), the pipeline
     * makes no progress, the sink keeps saying "not consumed", and playback
     * freezes at that timestamp until a seek flushes everything.
     *
     * So a trailing partial frame (an odd-sized decoder buffer) is carried
     * over and completed by the next buffer, and the output buffer is sized
     * exactly for the whole frames this call processes.
     */
    override fun queueInput(inputBuffer: ByteBuffer) {
        val frameBytes = inputAudioFormat.bytesPerFrame
        val incoming = inputBuffer.remaining()
        if (incoming == 0) return
        if (frameBytes <= 0) {
            // Not configured for anything: drop it rather than stall the pipeline.
            inputBuffer.position(inputBuffer.limit())
            return
        }
        val available = carryLength + incoming
        val frames = available / frameBytes
        if (frames == 0) {
            // Not even one whole frame yet: keep it for the next buffer.
            inputBuffer.get(carry, carryLength, incoming)
            carryLength += incoming
            EqDebug.partialFrame(incoming, frameBytes)
            return
        }
        val inputBytes = frames * frameBytes
        val fromInput = inputBytes - carryLength

        // The engine reads native memory, starting on a frame boundary: use the
        // caller's buffer in place when it is direct and nothing is carried
        // over, else gather into our own direct buffer.
        val source: ByteBuffer
        val sourceOffset: Int
        if (carryLength == 0 && inputBuffer.isDirect) {
            source = inputBuffer
            sourceOffset = inputBuffer.position()
        } else {
            if (heapInputCopy.capacity() < inputBytes) {
                heapInputCopy = ByteBuffer.allocateDirect(inputBytes).order(ByteOrder.nativeOrder())
            }
            heapInputCopy.clear()
            heapInputCopy.put(carry, 0, carryLength)
            val slice = inputBuffer.duplicate()
            slice.limit(slice.position() + fromInput)
            heapInputCopy.put(slice)
            source = heapInputCopy
            sourceOffset = 0
        }

        val output = replaceOutputBuffer(frames * outputAudioFormat.bytesPerFrame)
        val produced = withHandle(0) { engine ->
            val cfg = applyStudio(engine)
            var start = 0
            var written = 0
            while (start < frames) {
                val count = minOf(frames - start, 4096)
                val aux = reference.next(count, configuredRate, cfg.config, cfg.on)
                written += MobileEqNative.nativeProcessStudio(
                    engine, source, sourceOffset + start * frameBytes, count, formatCode,
                    output, written * outputAudioFormat.bytesPerFrame, aux,
                )
                start += count
            }
            written
        }
        // Consume what was processed, then carry the rest (less than one frame).
        inputBuffer.position(inputBuffer.position() + fromInput)
        carryLength = inputBuffer.remaining()
        if (carryLength > 0) {
            inputBuffer.get(carry, 0, carryLength)
            EqDebug.partialFrame(carryLength, frameBytes)
        }
        output.position(produced.coerceIn(0, frames) * outputAudioFormat.bytesPerFrame)
        output.flip()
        framesIn += frames
        reportEngineHealth()
    }

    /** Tells Logcat (EQ_DEBUG) when the engine repaired input or healed itself since the last buffer. */
    private fun reportEngineHealth() {
        withHandleUnit { engine ->
            val heals = MobileEqNative.nativeHealCount(engine)
            val repaired = MobileEqNative.nativeSanitizedSamples(engine)
            if (heals != lastHealCount) {
                EqDebug.nanHealed(heals - lastHealCount, framesIn, inputAudioFormat.sampleRate)
                lastHealCount = heals
            }
            if (repaired != lastSanitizedSamples) {
                EqDebug.corruptInput(repaired - lastSanitizedSamples, framesIn, inputAudioFormat.sampleRate)
                lastSanitizedSamples = repaired
            }
        }
    }

    override fun getOutput(): ByteBuffer {
        // Once all input is in and the last output taken, release what the
        // Studio and the protection limiter still hold, including short streams.
        if (super.isEnded() && !tailWritten) {
            tailWritten = true
            withHandleUnit { engine ->
                val latency = MobileEqNative.nativeLatencyFrames(engine)
                if (latency > 0) {
                    val output = replaceOutputBuffer(latency * outputAudioFormat.bytesPerFrame)
                    val produced = MobileEqNative.nativeDrain(engine, output, 0, latency)
                    output.position(produced.coerceIn(0, latency) * outputAudioFormat.bytesPerFrame)
                    output.flip()
                }
            }
        }
        return super.getOutput()
    }

    override fun isEnded(): Boolean = super.isEnded() && tailWritten

    override fun onReset() {
        configuredRate = 0
        configuredChannels = 0
        formatCode = 0
        tailWritten = false
        heapInputCopy = EMPTY_DIRECT
        carryLength = 0
        framesIn = 0
    }

    private fun acquireHandle(): Long {
        while (true) {
            val state = handleGate.get()
            if ((state and RELEASED_BIT) != 0L) return 0L
            if (handleGate.compareAndSet(state, state + 1L)) {
                val engine = handle
                if (engine == 0L) {
                    handleGate.decrementAndGet()
                    return 0L
                }
                return engine
            }
        }
    }

    private fun releaseHandle() {
        handleGate.decrementAndGet()
    }

    private inline fun <T> withHandle(default: T, block: (Long) -> T): T {
        val engine = acquireHandle()
        if (engine == 0L) return default
        return try {
            block(engine)
        } finally {
            releaseHandle()
        }
    }

    private inline fun withHandleUnit(block: (Long) -> Unit) {
        val engine = acquireHandle()
        if (engine == 0L) return
        try {
            block(engine)
        } finally {
            releaseHandle()
        }
    }

    companion object {
        private const val RELEASED_BIT = Long.MIN_VALUE
        private const val ACTIVE_MASK = Long.MAX_VALUE
        const val BAND_COUNT = MobileEqNative.BAND_COUNT
        const val MAX_BARS = MobileEqNative.MAX_BARS
        const val MIN_SAMPLE_RATE = 8_000
        const val MAX_SAMPLE_RATE = 384_000
        const val MAX_CHANNELS = 8

        /** Band centre frequencies, in Hz. */
        val BAND_FREQUENCIES = intArrayOf(31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)

        private val EMPTY_DIRECT: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())

        internal fun engineFormatOf(encoding: Int): Int = when (encoding) {
            C.ENCODING_PCM_16BIT -> MobileEqNative.FORMAT_PCM_16
            C.ENCODING_PCM_24BIT -> MobileEqNative.FORMAT_PCM_24_PACKED
            C.ENCODING_PCM_32BIT -> MobileEqNative.FORMAT_PCM_32
            C.ENCODING_PCM_FLOAT -> MobileEqNative.FORMAT_FLOAT
            else -> 0
        }
    }
}
