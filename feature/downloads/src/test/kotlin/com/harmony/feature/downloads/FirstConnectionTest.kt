package com.harmony.feature.downloads

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every socket that loses the race to a peer, or lands after it gave up, is closed. */
class FirstConnectionTest {
    private class Sock(val name: String)

    private val closed = mutableListOf<String>()
    private val race = FirstConnection<Sock> { closed += it.name }

    @Test
    fun theFirstWinsAndTheSecondIsClosed() = runBlocking {
        val direct = Sock("direct")
        race.offer(direct)
        race.offer(Sock("indirect"))
        assertSame(direct, race.await(1_000))
        assertEquals(listOf("indirect"), closed)
    }

    @Test
    fun aConnectionThatLandsAfterTheTimeoutIsClosed() = runBlocking {
        assertNull(race.await(10))
        race.offer(Sock("late"))
        assertEquals(listOf("late"), closed)
    }

    @Test
    fun aPendingConnectionThatArrivedButLostIsClosed() {
        val winner = Sock("direct")
        val pending = CompletableDeferred<Sock>().apply { complete(Sock("indirect")) }
        FirstConnection.discard(pending, winner) { closed += it.name }
        assertEquals(listOf("indirect"), closed)
    }

    @Test
    fun theWinnerIsNeverClosedAsAPendingOne() {
        val winner = Sock("indirect")
        val pending = CompletableDeferred<Sock>().apply { complete(winner) }
        FirstConnection.discard(pending, winner) { closed += it.name }
        assertTrue(closed.isEmpty())
    }

    @Test
    fun aPendingConnectionThatNeverArrivedIsCancelled() {
        val pending = CompletableDeferred<Sock>()
        FirstConnection.discard(pending, null) { closed += it.name }
        assertTrue(pending.isCancelled)
        assertTrue(closed.isEmpty())
    }
}
