package com.harmony.feature.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotiFlacProviderOrderTest {
    private val priority = listOf("tidal-web", "qobuz-web", "deezer", "amazon")

    @Test
    fun withNoCheckPendingThePriorityStays() {
        assertEquals(priority, SpotiFlacProviderOrder.checksLast(priority, emptySet()))
    }

    @Test
    fun sourcesWaitingForACheckAreAskedLastInTheirOwnOrder() {
        assertEquals(
            listOf("tidal-web", "deezer", "qobuz-web", "amazon"),
            SpotiFlacProviderOrder.checksLast(priority, setOf("amazon", "QOBUZ-WEB")),
        )
    }

    @Test
    fun everySourceIsStillAsked() {
        val all = priority.toSet()
        assertEquals(priority, SpotiFlacProviderOrder.checksLast(priority, all))
    }

    @Test
    fun onlyATimeoutEarnsASecondTurn() {
        assertTrue(SpotiFlacProviderOrder.isSlowStream("timeout"))
        assertTrue(SpotiFlacProviderOrder.isSlowStream("provider_timeout"))
        listOf("not_found", "verification_required", "rate_limit", "api_error", "").forEach {
            assertFalse(it, SpotiFlacProviderOrder.isSlowStream(it))
        }
    }
}
