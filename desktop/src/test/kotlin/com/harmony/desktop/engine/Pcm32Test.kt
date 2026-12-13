package com.harmony.desktop.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Pcm32Test {
    @Test fun aSampleRoundTrips() {
        val b = ByteArray(4)
        for (v in intArrayOf(0, 1, -1, 0x12345600, Int.MIN_VALUE, Int.MAX_VALUE)) {
            Pcm32.put(b, 0, v)
            assertEquals(v, Pcm32.get(b, 0))
        }
    }

    @Test fun a24BitSampleReachesTheCardWhole() {
        // 0x123456 as 24-bit, held in the top three bytes of 32.
        val src = ByteArray(8)
        Pcm32.put(src, 0, 0x12345600)
        Pcm32.put(src, 4, -0x100) // -1 in 24-bit
        val out = ByteArray(8)
        assertEquals(6, Pcm32.narrow(src, 0, 8, 3, out))
        assertArrayEquals(byteArrayOf(0x56, 0x34, 0x12, -1, -1, -1), out.copyOf(6))
    }

    @Test fun sixteenBitKeepsTheTopTwoBytes() {
        val src = ByteArray(4).also { Pcm32.put(it, 0, 0x12345600) }
        val out = ByteArray(4)
        assertEquals(2, Pcm32.narrow(src, 0, 4, 2, out))
        assertArrayEquals(byteArrayOf(0x34, 0x12), out.copyOf(2))
    }

    @Test fun a24BitSampleSurvivesTheEnginesFloatPath() {
        // What process() does when nothing changes: Int → Float → back must be exact for 24-bit.
        for (v24 in intArrayOf(0x7FFFFF, -0x800000, 1, -1, 0x123456)) {
            val v = v24 shl 8
            val f = v / 2_147_483_648f
            assertEquals(v, (f * 2_147_483_648.0).toLong().toInt())
        }
    }
}
