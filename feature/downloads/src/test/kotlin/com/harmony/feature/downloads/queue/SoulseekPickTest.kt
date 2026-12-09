package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.SoulseekSearchCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SoulseekPickTest {
    private fun peer(
        id: String,
        user: String = id,
        score: Int = 90,
        free: Boolean = true,
        queue: Int = 0,
        speed: Long = 1_000_000,
    ) = SoulseekSearchCandidate(
        id = id, username = user, filename = "Music\\$id.flac", sizeBytes = 30_000_000, extension = "flac",
        freeUploadSlot = free, averageSpeedBytesPerSecond = speed, queueLength = queue, score = score,
        recommendation = "",
    )

    @Test fun `free slot, then short queue, then speed, then score`() {
        val results = listOf(
            peer("busy", free = false, queue = 0, speed = 9_000_000),
            peer("slow", speed = 100_000),
            peer("fast", speed = 5_000_000),
            peer("fastWorse", speed = 5_000_000, score = 85),
            peer("queued", free = true, queue = 3, speed = 9_000_000),
        )
        assertEquals(listOf("fast", "fastWorse", "slow", "queued", "busy"), SoulseekPick.fastest(results).map { it.id })
    }

    @Test fun `only close matches compete on speed`() {
        val results = listOf(
            peer("best", score = 98, speed = 100),
            peer("close", score = 89, speed = 200),
            peer("far", score = 87, speed = 9_000_000),
        )
        // 98 - 10 = 88: "far" is out, however fast.
        assertEquals(listOf("close", "best"), SoulseekPick.fastest(results).map { it.id })
    }

    @Test fun `the floor is 65 even when every match is weak`() {
        val results = listOf(peer("a", score = 70), peer("b", score = 60))
        assertEquals(listOf("a"), SoulseekPick.fastest(results).map { it.id })
    }

    @Test fun `nothing close keeps everything the listener can see, and nothing for unattended downloads`() {
        // All below 65: the safe pool would be empty, so the whole list stays…
        val results = listOf(peer("a", score = 50), peer("b", score = 40))
        assertEquals(2, SoulseekPick.fastest(results).size)
        // …except when nobody chose: a playlist never takes a weak match.
        assertEquals(0, SoulseekPick.fastest(results, strict = true).size)
        assertEquals(0, SoulseekPick.attemptOrder(results).size)
        assertEquals(listOf("b", "a"), SoulseekPick.attemptOrder(results, chosen = results[1]).map { it.id })
    }

    @Test fun `one file per peer and the tapped one first`() {
        val results = listOf(
            peer("a1", user = "Ann", speed = 9),
            peer("a2", user = "ann", speed = 8),
            peer("b", user = "Bob", speed = 7),
            peer("c", user = "Cy", speed = 1),
        )
        val chosen = results.last()
        assertEquals(listOf("c", "a1", "b"), SoulseekPick.attemptOrder(results, chosen).map { it.id })
        assertEquals(listOf("a1", "b", "c"), SoulseekPick.attemptOrder(results).map { it.id })
    }

    @Test fun `attempts stop at the limit`() {
        val results = (1..15).map { peer("p$it", speed = it.toLong()) }
        assertEquals(SoulseekPick.MAX_SOURCES, SoulseekPick.attemptOrder(results).size)
        assertEquals(3, SoulseekPick.attemptOrder(results, max = 3).size)
    }

    @Test fun `the race winner goes second, never first`() {
        val a = peer("a"); val b = peer("b"); val c = peer("c")
        assertEquals(listOf(a, c, b), SoulseekPick.withRaceWinner(listOf(a, b, c), c))
        assertEquals(listOf(a, b, c), SoulseekPick.withRaceWinner(listOf(a, b, c), a))
        assertEquals(listOf(a, b, c), SoulseekPick.withRaceWinner(listOf(a, b, c), null))
        // A winner outside the list (raced but deduplicated) still gets its turn.
        val d = peer("d")
        assertEquals(listOf(a, d, b, c), SoulseekPick.withRaceWinner(listOf(a, b, c), d))
    }

    @Test fun `wait for the shallowest known queue, then any that answered`() {
        val a = peer("a"); val b = peer("b"); val c = peer("c")
        assertEquals(b, SoulseekPick.patientTarget(listOf(a to 0, b to 2, c to 7))?.first)
        assertEquals(a, SoulseekPick.patientTarget(listOf(a to 0))?.first)
        assertNull(SoulseekPick.patientTarget(emptyList()))
    }
}
