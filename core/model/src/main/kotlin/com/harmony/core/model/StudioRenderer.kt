package com.harmony.core.model

import java.nio.ByteBuffer

/** Automation timestamps address input frames, independent of host block size. */
data class StudioEvent(val frame: Int, val settings: ClarityStudio, val enabled: Boolean = true)

data class StudioRenderResult(
    val inputFrames: Int, val outputFrames: Int, val latency: Int, val firstOutputAt: Int,
    val telemetry: FloatArray, val elapsedNs: Long, val threadCpuNs: Long?, val p95Ns: Long, val p99Ns: Long,
    val maxBlockNs: Long, val blocks: Int, val overruns: Int,
)

/** Non-real-time, no media library access. The caller owns the destination.
 * Blocks handed to emit are valid until it returns, starting at byte zero. */
object StudioRenderer {
    fun render(
        input: StudioWave,
        events: List<StudioEvent>,
        reference: StudioWave? = null,
        offline: Boolean = true,
        blockSizes: IntArray = intArrayOf(1024),
        swapChannels: Boolean = false,
        threadCpuClock: (() -> Long)? = null,
        emit: (ByteBuffer, Int) -> Unit,
    ): StudioRenderResult {
        require(events.firstOrNull()?.frame == 0)
        require(events.zipWithNext().all { (a,b) -> a.frame < b.frame })
        require(events.last().frame < input.frames)
        require(blockSizes.isNotEmpty() && blockSizes.all { it in 1..65536 })
        require(!swapChannels || input.channels == 2)
        val channels = input.channels
        val telemetry = FloatArray(ClarityStudio.READOUT)
        val timings = ArrayList<Long>()
        var inputFrame = 0
        var outputFrame = 0
        var event = 0
        var overrun = 0
        var threadCpuNs = 0L
        var firstOutputAt = -1
        val settings = events.map { it.copy(settings = it.settings.safe()) }
        StudioProcessor(input.rate, channels, blockSizes.max(), offline).use { dsp ->
            dsp.reference.source = reference
            while (inputFrame < input.frames) {
                val next = settings.getOrNull(event+1)?.frame ?: input.frames
                val count = minOf(next-inputFrame,blockSizes[timings.size % blockSizes.size])
                val current = settings[event]
                for (i in 0 until count) {
                    for (ch in 0 until channels) {
                        val sample = input.sample(inputFrame + i, if (swapChannels) 1-ch else ch)
                        dsp.pcm.putFloat((i * channels + ch)*4, sample)
                    }
                }
                val cpu = threadCpuClock?.invoke() ?: 0L
                val start = System.nanoTime()
                val produced = dsp.process(count,current.settings,current.enabled,session = false)
                val elapsed = System.nanoTime() - start
                if (threadCpuClock != null) threadCpuNs += (threadCpuClock() - cpu).coerceAtLeast(0)
                timings.add(elapsed)
                if (elapsed * input.rate > 1_000_000_000L * count) overrun++
                if (produced > 0) {
                    if (firstOutputAt < 0) firstOutputAt = inputFrame + count - produced
                    emit(dsp.pcm,produced)
                }
                inputFrame += count
                outputFrame += produced
                if (inputFrame == next) event++
            }
            while (dsp.pending > 0) {
                val frames = dsp.drain()
                if (firstOutputAt < 0) firstOutputAt = dsp.latency
                emit(dsp.pcm,frames)
                outputFrame += frames
            }
            check(outputFrame == input.frames)
            check(dsp.poll(telemetry) && telemetry.all { it.isFinite() })
            timings.sort()
            return StudioRenderResult(input.frames,outputFrame,dsp.latency,firstOutputAt,telemetry,
                timings.sum(),if (threadCpuClock == null) null else threadCpuNs,
                timings[(timings.lastIndex * 0.95).toInt()],timings[(timings.lastIndex * 0.99).toInt()],
                timings.last(),timings.size,overrun)
        }
    }
}
