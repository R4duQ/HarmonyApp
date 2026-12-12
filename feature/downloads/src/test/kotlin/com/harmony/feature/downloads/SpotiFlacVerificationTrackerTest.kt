package com.harmony.feature.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotiFlacVerificationTrackerTest {
    @Test
    fun aFailedOrMismatchedPreflightCannotMarkTheSourceReady() {
        fun read(raw: String) = SpotiFlacVerificationTracker.pendingRequest("amazon", raw)
        assertNull(read(""))
        assertEquals("amazon", read("""{"extension_id":"amazon","auth_url":"https://example.org"}""")?.getString("extension_id"))
        for (invalid in listOf("invalid", "{}", """{"extension_id":"deezer"}""")) {
            val error = runCatching { read(invalid) }.exceptionOrNull() as SpotiFlacException
            assertEquals("verification_check_failed", error.errorType)
            assertEquals("amazon", error.provider)
        }
    }


    @Test
    fun multiProviderPersistedStateDoesNotOverwriteSiblings() {
        val ttl = 300_000L
        var json: String? = null
        json = SpotiFlacVerificationTracker.putPersistedPendingState(json, "tidal-web", "digest-tidal", 1_000L, ttl)
        json = SpotiFlacVerificationTracker.putPersistedPendingState(json, "qobuz-web", "digest-qobuz", 1_100L, ttl)
        json = SpotiFlacVerificationTracker.putPersistedPendingState(json, "deezer", "digest-deezer", 1_200L, ttl)
        json = SpotiFlacVerificationTracker.putPersistedPendingState(json, "amazon", "digest-amazon", 1_300L, ttl)

        assertEquals(
            "tidal-web",
            SpotiFlacVerificationTracker.resolvePersistedPendingProvider(json, "digest-tidal", 5_000L, ttl).first,
        )
        assertEquals(
            "qobuz-web",
            SpotiFlacVerificationTracker.resolvePersistedPendingProvider(json, "digest-qobuz", 5_000L, ttl).first,
        )
        assertEquals(
            "deezer",
            SpotiFlacVerificationTracker.resolvePersistedPendingProvider(json, "digest-deezer", 5_000L, ttl).first,
        )
        assertEquals(
            "amazon",
            SpotiFlacVerificationTracker.resolvePersistedPendingProvider(json, "digest-amazon", 5_000L, ttl).first,
        )

        val afterRemove = SpotiFlacVerificationTracker.removePersistedPendingState(json, "tidal-web")
        assertNull(
            SpotiFlacVerificationTracker.resolvePersistedPendingProvider(afterRemove, "digest-tidal", 5_000L, ttl).first,
        )
        assertEquals(
            "amazon",
            SpotiFlacVerificationTracker.resolvePersistedPendingProvider(afterRemove, "digest-amazon", 5_000L, ttl).first,
        )
    }

    @Test
    fun expiredPersistedStateEntriesArePruned() {
        val ttl = 10_000L
        var json: String? = null
        json = SpotiFlacVerificationTracker.putPersistedPendingState(json, "tidal-web", "digest-old", 1_000L, ttl)
        json = SpotiFlacVerificationTracker.putPersistedPendingState(json, "qobuz-web", "digest-fresh", 9_000L, ttl)

        val (oldMatch, pruned) = SpotiFlacVerificationTracker.resolvePersistedPendingProvider(
            existingJson = json,
            stateDigest = "digest-old",
            nowWallMs = 15_000L,
            ttlMs = ttl,
        )
        assertNull(oldMatch)
        assertEquals(
            "qobuz-web",
            SpotiFlacVerificationTracker.resolvePersistedPendingProvider(pruned, "digest-fresh", 15_000L, ttl).first,
        )
    }

    @Test
    fun suppressesOnlyStaleCompletedChallengeMatchingStateOrUrl() {
        val tracker = SpotiFlacVerificationTracker(ttlMs = 300_000L)
        tracker.recordCompleted(
            providerId = "tidal-web",
            stateDigest = "state-1",
            verificationUrlDigest = "url-1",
            nowElapsedMs = 1_000L,
        )

        assertTrue(tracker.isStaleCompletedChallenge("tidal-web", "state-1", "url-1", 5_000L))
        assertTrue(tracker.isStaleCompletedChallenge("TIDAL-WEB", null, "url-1", 5_000L))
        assertFalse(tracker.isStaleCompletedChallenge("tidal-web", "state-2", "url-2", 5_000L))
        assertFalse(tracker.isStaleCompletedChallenge("qobuz-web", "state-1", "url-1", 5_000L))
        assertFalse(tracker.isStaleCompletedChallenge("tidal-web", "state-1", "url-1", 400_000L))

        tracker.invalidateCompleted("tidal-web")
        assertFalse(tracker.isStaleCompletedChallenge("tidal-web", "state-1", "url-1", 5_000L))
    }

    @Test
    fun findCompletedProviderForStateHandlesDuplicateCallbacksAndExpiry() {
        val tracker = SpotiFlacVerificationTracker(ttlMs = 60_000L)
        tracker.recordCompleted("tidal-web", stateDigest = "state-abc", verificationUrlDigest = null, nowElapsedMs = 10_000L)

        assertEquals("tidal-web", tracker.findCompletedProviderForState("state-abc", nowElapsedMs = 20_000L))
        assertNull(tracker.findCompletedProviderForState("other-state", nowElapsedMs = 20_000L))
        assertNull(tracker.findCompletedProviderForState("state-abc", nowElapsedMs = 80_000L))
    }

    @Test
    fun parsesGrantCompletionVariantsSafely() {
        assertTrue(SpotiFlacVerificationTracker.parseGrantCompletion("""{"success":true}""").completed)
        assertTrue(SpotiFlacVerificationTracker.parseGrantCompletion("""{"ok":true}""").completed)
        assertTrue(SpotiFlacVerificationTracker.parseGrantCompletion("""{"completed":true}""").completed)
        assertTrue(SpotiFlacVerificationTracker.parseGrantCompletion("""{"status":"verified"}""").completed)

        val rejected = SpotiFlacVerificationTracker.parseGrantCompletion("""{"success":false,"error":"grant expired"}""")
        assertFalse(rejected.completed)
        assertEquals("grant expired", rejected.errorMessage)

        val okWithError = SpotiFlacVerificationTracker.parseGrantCompletion("""{"ok":true,"error":"something failed"}""")
        assertFalse(okWithError.completed)

        assertFalse(SpotiFlacVerificationTracker.parseGrantCompletion("not json").completed)
        assertFalse(SpotiFlacVerificationTracker.parseGrantCompletion("").completed)
    }

    @Test
    fun activeKeyTimerPersistsPerProviderAndExpiresCleanly() {
        val ttl = SpotiFlacVerificationTracker.ACTIVE_KEY_TTL_MS
        var json: String? = null
        json = SpotiFlacVerificationTracker.putActiveKeyExpiry(json, "tidal-web", nowWallMs = 10_000L, ttlMs = ttl)
        json = SpotiFlacVerificationTracker.putActiveKeyExpiry(json, "qobuz-web", nowWallMs = 60_000L, ttlMs = ttl)

        val activeAtMid = SpotiFlacVerificationTracker.readActiveKeyExpiries(json, nowWallMs = 15 * 60_000L, ttlMs = ttl)
        assertEquals(2, activeAtMid.size)
        assertEquals(16, SpotiFlacVerificationTracker.remainingActiveMinutes(activeAtMid["tidal-web"]!!, 15 * 60_000L))
        assertEquals(16, SpotiFlacVerificationTracker.remainingActiveMinutes(activeAtMid["qobuz-web"]!!, 15 * 60_000L))

        val afterInvalidate = SpotiFlacVerificationTracker.removeActiveKeyExpiry(json, "TIDAL-WEB")
        val remainingAfterInvalidate = SpotiFlacVerificationTracker.readActiveKeyExpiries(afterInvalidate, nowWallMs = 15 * 60_000L, ttlMs = ttl)
        assertNull(remainingAfterInvalidate["tidal-web"])
        assertTrue(remainingAfterInvalidate.containsKey("qobuz-web"))

        val afterExpiry = SpotiFlacVerificationTracker.readActiveKeyExpiries(json, nowWallMs = 10_000L + ttl + 1L, ttlMs = ttl)
        assertNull(afterExpiry["tidal-web"])
        assertTrue(afterExpiry.containsKey("qobuz-web"))
        assertNull(SpotiFlacVerificationTracker.remainingActiveMinutes(10_000L, 10_000L))
    }
}
