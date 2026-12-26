package com.harmony.data.analysis.discogs

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin streaming log-mel spectrogram extractor matching Essentia's
 * `TensorflowInputMusiCNN` front-end expected by `discogs-effnet-bsdynamic-1.onnx`:
 *
 *  - Mono audio resampled linearly to 16,000 Hz
 *  - Periodic Hann window, frameSize = 512, hopSize = 256 (50% overlap)
 *  - Power spectrum bins 0..256 (0..8,000 Hz)
 *  - 96 Slaney-mel triangular bands with `unit_tri` area normalization
 *  - Dynamic range compression: `log10(10000 * mel + 1)`
 *  - Sliced into up to [MAX_PATCHES] evenly spaced 128-frame patches (~2.06 s each)
 */
class DiscogsMelExtractor(
    private val inputSampleRate: Int,
) {
    data class MelPatches(val data: FloatArray, val numPatches: Int)

    private var buffer = FloatArray(INITIAL_CAPACITY)
    private var size = 0
    private val step = inputSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
    private var phase = 0.0
    private var prevSample = 0f
    private var hasPrev = false

    /** Feeds mono float PCM samples from [AudioDecoder] into the resampled 16 kHz buffer. */
    fun process(samples: FloatArray, count: Int) {
        if (count <= 0 || size >= MAX_BUFFER_SAMPLES || inputSampleRate <= 0) return
        val n = minOf(count, samples.size)
        if (inputSampleRate == TARGET_SAMPLE_RATE) {
            val take = minOf(n, MAX_BUFFER_SAMPLES - size)
            ensureCapacity(size + take)
            samples.copyInto(buffer, size, 0, take)
            size += take
            return
        }
        var idx = 0
        if (!hasPrev) {
            prevSample = samples[0]
            hasPrev = true
            append(prevSample)
            phase += step
            idx = 1
        }
        while (idx < n && size < MAX_BUFFER_SAMPLES) {
            val curr = samples[idx]
            while (phase <= 1.0 && size < MAX_BUFFER_SAMPLES) {
                val t = phase.toFloat()
                append(prevSample + (curr - prevSample) * t)
                phase += step
            }
            phase -= 1.0
            prevSample = curr
            idx++
        }
    }

    private fun append(value: Float) {
        if (size >= buffer.size) ensureCapacity(size + 1)
        buffer[size++] = value
    }

    private fun ensureCapacity(needed: Int) {
        if (needed <= buffer.size) return
        val newCap = minOf(MAX_BUFFER_SAMPLES, maxOf(needed, buffer.size * 2))
        buffer = buffer.copyOf(newCap)
    }

    /**
     * Computes evenly spaced `[numPatches, 128, 96]` log-mel patches, or returns
     * `null` if the track is shorter than one patch (~2.06 s) or effectively silent.
     */
    fun finish(): MelPatches? {
        if (size < SAMPLES_PER_PATCH) return null

        // Check overall RMS quickly to avoid indexing silence.
        var sumSq = 0.0
        val rmsStride = maxOf(1, size / 8_192)
        var rmsCount = 0
        var p = 0
        while (p < size) {
            val v = buffer[p].toDouble()
            sumSq += v * v
            rmsCount++
            p += rmsStride
        }
        if (rmsCount == 0 || sqrt(sumSq / rmsCount) < MIN_RMS) return null

        val longTrack = size > TARGET_SAMPLE_RATE * 25
        val regionStart = if (longTrack) (size * 0.10).toInt() else 0
        val regionEnd = if (longTrack) (size * 0.90).toInt() else size
        val regionLen = regionEnd - regionStart
        if (regionLen < SAMPLES_PER_PATCH) return null

        val numPatches = minOf(MAX_PATCHES, regionLen / SAMPLES_PER_PATCH).coerceAtLeast(1)
        val out = FloatArray(numPatches * PATCH_FRAMES * MEL_BANDS)
        val re = FloatArray(FRAME_SIZE)
        val im = FloatArray(FRAME_SIZE)
        val power = FloatArray(FFT_BINS)

        val slack = regionLen - SAMPLES_PER_PATCH
        for (patchIdx in 0 until numPatches) {
            val start = if (numPatches == 1) {
                regionStart + slack / 2
            } else {
                regionStart + ((slack.toLong() * patchIdx) / (numPatches - 1)).toInt()
            }
            val patchOffset = patchIdx * PATCH_FRAMES * MEL_BANDS
            for (frame in 0 until PATCH_FRAMES) {
                val frameStart = start + frame * HOP_SIZE
                for (i in 0 until FRAME_SIZE) {
                    re[i] = buffer[frameStart + i] * HANN_WINDOW[i]
                    im[i] = 0f
                }
                fft512(re, im)
                for (k in 0 until FFT_BINS) {
                    val r = re[k]
                    val m = im[k]
                    power[k] = r * r + m * m
                }
                val outRow = patchOffset + frame * MEL_BANDS
                for (band in 0 until MEL_BANDS) {
                    val startBin = FILTER_START[band]
                    val weights = FILTER_WEIGHTS[band]
                    var mel = 0.0
                    for (j in weights.indices) {
                        mel += power[startBin + j] * weights[j]
                    }
                    out[outRow + band] = log10(10_000.0 * mel + 1.0).toFloat()
                }
            }
        }
        return MelPatches(out, numPatches)
    }

    companion object {
        const val TARGET_SAMPLE_RATE = 16_000
        const val FRAME_SIZE = 512
        const val HOP_SIZE = 256
        const val MEL_BANDS = 96
        const val PATCH_FRAMES = 128
        const val MAX_PATCHES = 8
        const val SAMPLES_PER_PATCH = (PATCH_FRAMES - 1) * HOP_SIZE + FRAME_SIZE // 33,024 samples (~2.064s)

        private const val FFT_BINS = FRAME_SIZE / 2 + 1 // 257 bins (0..8 kHz)
        private const val MAX_BUFFER_SECONDS = 90
        private const val MAX_BUFFER_SAMPLES = TARGET_SAMPLE_RATE * MAX_BUFFER_SECONDS // 1,440,000 (~5.7 MB)
        private const val INITIAL_CAPACITY = TARGET_SAMPLE_RATE * 10
        private const val MIN_RMS = 1e-4

        private val HANN_WINDOW: FloatArray = FloatArray(FRAME_SIZE) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / FRAME_SIZE))).toFloat()
        }

        private val BIT_REVERSE: IntArray = IntArray(FRAME_SIZE) { i ->
            var x = i
            var r = 0
            repeat(9) {
                r = (r shl 1) or (x and 1)
                x = x ushr 1
            }
            r
        }

        private val TWIDDLE_COS: FloatArray = FloatArray(FRAME_SIZE / 2) { k ->
            cos(-2.0 * PI * k / FRAME_SIZE).toFloat()
        }
        private val TWIDDLE_SIN: FloatArray = FloatArray(FRAME_SIZE / 2) { k ->
            sin(-2.0 * PI * k / FRAME_SIZE).toFloat()
        }

        // Precomputed Slaney-mel triangular filterbank with unit_tri area normalization.
        private val FILTER_START = IntArray(MEL_BANDS)
        private val FILTER_WEIGHTS: Array<FloatArray> = buildMelFilterbank()

        private fun hzToSlaneyMel(hz: Double): Double {
            val fSp = 200.0 / 3.0
            val minLogHz = 1000.0
            val minLogMel = minLogHz / fSp
            val logStep = ln(6.4) / 27.0
            return if (hz < minLogHz) {
                hz / fSp
            } else {
                minLogMel + ln(hz / minLogHz) / logStep
            }
        }

        private fun slaneyMelToHz(mel: Double): Double {
            val fSp = 200.0 / 3.0
            val minLogHz = 1000.0
            val minLogMel = minLogHz / fSp
            val logStep = ln(6.4) / 27.0
            return if (mel < minLogMel) {
                fSp * mel
            } else {
                minLogHz * kotlin.math.exp(logStep * (mel - minLogMel))
            }
        }

        private fun buildMelFilterbank(): Array<FloatArray> {
            val fMin = 0.0
            val fMax = TARGET_SAMPLE_RATE / 2.0
            val melMin = hzToSlaneyMel(fMin)
            val melMax = hzToSlaneyMel(fMax)
            val melPoints = DoubleArray(MEL_BANDS + 2) { i ->
                slaneyMelToHz(melMin + (melMax - melMin) * i / (MEL_BANDS + 1))
            }
            val fftFreqs = DoubleArray(FFT_BINS) { k -> k * fMax / (FFT_BINS - 1) }

            return Array(MEL_BANDS) { m ->
                val fLeft = melPoints[m]
                val fCenter = melPoints[m + 1]
                val fRight = melPoints[m + 2]
                val areaNorm = if (fRight > fLeft) 2.0 / (fRight - fLeft) else 1.0

                var first = -1
                var last = -1
                val temp = DoubleArray(FFT_BINS)
                for (k in 0 until FFT_BINS) {
                    val f = fftFreqs[k]
                    val w = when {
                        f >= fLeft && f <= fCenter && fCenter > fLeft -> (f - fLeft) / (fCenter - fLeft)
                        f > fCenter && f <= fRight && fRight > fCenter -> (fRight - f) / (fRight - fCenter)
                        else -> 0.0
                    } * areaNorm
                    if (w > 0.0) {
                        temp[k] = w
                        if (first == -1) first = k
                        last = k
                    }
                }
                if (first == -1) {
                    FILTER_START[m] = 0
                    FloatArray(0)
                } else {
                    FILTER_START[m] = first
                    FloatArray(last - first + 1) { j -> temp[first + j].toFloat() }
                }
            }
        }

        private fun fft512(re: FloatArray, im: FloatArray) {
            for (i in 0 until FRAME_SIZE) {
                val j = BIT_REVERSE[i]
                if (j > i) {
                    val tr = re[i]; re[i] = re[j]; re[j] = tr
                    val ti = im[i]; im[i] = im[j]; im[j] = ti
                }
            }
            var len = 2
            while (len <= FRAME_SIZE) {
                val half = len ushr 1
                val twiddleStride = FRAME_SIZE / len
                var base = 0
                while (base < FRAME_SIZE) {
                    var k = 0
                    while (k < half) {
                        val twIdx = k * twiddleStride
                        val wr = TWIDDLE_COS[twIdx]
                        val wi = TWIDDLE_SIN[twIdx]
                        val i1 = base + k
                        val i2 = i1 + half
                        val tr = wr * re[i2] - wi * im[i2]
                        val ti = wr * im[i2] + wi * re[i2]
                        re[i2] = re[i1] - tr
                        im[i2] = im[i1] - ti
                        re[i1] += tr
                        im[i1] += ti
                        k++
                    }
                    base += len
                }
                len = len shl 1
            }
        }
    }
}
