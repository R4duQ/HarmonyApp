package com.harmony.core.model

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Standalone native block owner for Windows and the offline renderer. The
 * application loads harmonyeq first. A single playback thread (or its existing
 * DSP lock) owns all operations except poll, which never waits on the owner.
 */
class StudioProcessor(
    val rate: Int, val channels: Int, val capacity: Int, private val rendering: Boolean = false,
) : AutoCloseable {
    init { require(rate in 8000..384000 && channels in 1..8 && capacity in 1..65536) }
    val pcm: ByteBuffer = ByteBuffer.allocateDirect(capacity * channels * 4).order(ByteOrder.nativeOrder())
    val reference = StudioFeed(capacity)
    private var handle = ClarityNative.create(rate, channels).also { check(it != 0L) }
    private val controls = FloatArray(ClarityStudio.PATCH)
    private val telemetry = FloatArray(ClarityStudio.READOUT)
    @Volatile private var serial = 0L
    private var applied: ClarityStudio? = null
    private var lastOn = false
    private var lastSession = false
    private var lastClear = -1
    var latency = 0
        private set
    var pending = 0
        private set
    private var operation = 1

    /** A hard boundary discards a seek's old tail. A crossfade keeps it. */
    fun startFrame(position: Long, crossfade: Boolean = false) {
        reference.seekFrame(position)
        operation = if (crossfade && operation != 1) 2 else 1
        if (!crossfade) { pending = 0; latency = 0 }
    }

    fun process(
        count: Int, config: ClarityStudio, enabled: Boolean, session: Boolean = !rendering && StudioSession.bypassed,
    ): Int {
        check(handle != 0L && count in 0..capacity)
        val clear = StudioSession.clearPeaks.get()
        if (operation != 0 || applied !== config || lastOn != enabled || lastSession != session || lastClear != clear) {
            config.patch(controls, enabled, rendering, session, clear)
            latency = ClarityNative.update(handle, controls, operation)
            check(latency >= 0)
            applied = config
            lastOn = enabled
            lastSession = session
            lastClear = clear
            operation = 0
        }
        val aux = reference.next(count, rate, config, enabled)
        val written = runBlock(count, aux, false)
        pending += count - written
        return written
    }

    fun drain(): Int {
        if (pending == 0) return 0
        val written = runBlock(minOf(capacity, pending), null, true)
        check(written > 0) { "Clarity lost its tail" }
        pending -= written
        return written
    }

    private fun runBlock(count: Int, aux: ByteBuffer?, draining: Boolean): Int {
        serial++
        return try {
            val written = ClarityNative.process(handle, pcm, count, aux, draining, telemetry)
            check(written in 0..count)
            written
        } finally {
            serial++
        }
    }

    fun poll(into: FloatArray): Boolean {
        require(into.size >= ClarityStudio.READOUT)
        val before = serial
        if (before and 1L != 0L || before == 0L) return false
        telemetry.copyInto(into)
        return before == serial
    }

    override fun close() {
        val token = handle
        handle = 0
        if (token != 0L) ClarityNative.destroy(token)
    }
}
