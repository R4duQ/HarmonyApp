package com.harmony.feature.downloads

import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks recently completed provider verifications and multi-provider pending
 * callback states so a stale Mornye challenge is never re-surfaced as unverified
 * after its callback grant has already completed.
 */
internal class SpotiFlacVerificationTracker(private val ttlMs: Long) {

    data class CompletedRecord(
        val providerId: String,
        val stateDigest: String?,
        val verificationUrlDigest: String?,
        val completedAtElapsedMs: Long,
    )

    data class GrantCompletionVerdict(
        val completed: Boolean,
        val errorMessage: String? = null,
    )

    private val completedByProvider = ConcurrentHashMap<String, CompletedRecord>()

    fun recordCompleted(
        providerId: String,
        stateDigest: String?,
        verificationUrlDigest: String?,
        nowElapsedMs: Long,
    ) {
        val key = normalizeKey(providerId)
        if (key.isEmpty()) return
        completedByProvider[key] = CompletedRecord(
            providerId = providerId.trim(),
            stateDigest = stateDigest?.takeIf(String::isNotBlank),
            verificationUrlDigest = verificationUrlDigest?.takeIf(String::isNotBlank),
            completedAtElapsedMs = nowElapsedMs,
        )
    }

    fun invalidateCompleted(providerId: String) {
        val key = normalizeKey(providerId)
        if (key.isNotEmpty()) completedByProvider.remove(key)
    }

    fun isStaleCompletedChallenge(
        providerId: String,
        stateDigest: String?,
        verificationUrlDigest: String?,
        nowElapsedMs: Long,
    ): Boolean {
        val key = normalizeKey(providerId)
        if (key.isEmpty()) return false
        val record = completedByProvider[key] ?: return false
        val ageMs = nowElapsedMs - record.completedAtElapsedMs
        if (ageMs < 0L || ageMs > ttlMs) {
            completedByProvider.remove(key, record)
            return false
        }
        if (stateDigest != null && record.stateDigest != null) {
            return constantTimeEquals(record.stateDigest, stateDigest)
        }
        if (verificationUrlDigest != null && record.verificationUrlDigest != null) {
            return constantTimeEquals(record.verificationUrlDigest, verificationUrlDigest)
        }
        return stateDigest == null &&
            verificationUrlDigest == null &&
            ageMs < RECENT_EMPTY_CHALLENGE_GRACE_MS
    }

    fun findCompletedProviderForState(stateDigest: String, nowElapsedMs: Long): String? {
        if (stateDigest.isBlank()) return null
        val iterator = completedByProvider.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val record = entry.value
            val ageMs = nowElapsedMs - record.completedAtElapsedMs
            if (ageMs < 0L || ageMs > ttlMs) {
                iterator.remove()
                continue
            }
            if (record.stateDigest != null && constantTimeEquals(record.stateDigest, stateDigest)) {
                return record.providerId
            }
        }
        return null
    }

    companion object {
        /** Mornye returns an empty result only after a successful preflight.
         * Invalid data must never create a cached active session. */
        fun pendingRequest(providerId: String, raw: String): JSONObject? {
            if (raw.isBlank()) return null
            val request = runCatching { JSONObject(raw) }.getOrNull()
            if (request == null || !request.optString("extension_id").equals(providerId, ignoreCase = true)) {
                throw SpotiFlacException("The source could not confirm its session.", "verification_check_failed", provider = providerId)
            }
            return request
        }

        /** How long a verified or recently delivering provider key stays trusted before re-checking. */
        const val ACTIVE_KEY_TTL_MS = 30L * 60L * 1_000L
        private const val CLOCK_SKEW_GUARD_MS = 60_000L
        private const val RECENT_EMPTY_CHALLENGE_GRACE_MS = 15_000L
        private val SUCCESS_STATUSES = setOf("ok", "success", "verified", "completed")

        fun putActiveKeyExpiry(
            existingJson: String?,
            providerId: String,
            nowWallMs: Long,
            ttlMs: Long = ACTIVE_KEY_TTL_MS,
        ): String {
            val root = parseAndPruneActiveKeys(existingJson, nowWallMs, ttlMs)
            val normalizedProvider = providerId.trim()
            if (normalizedProvider.isNotEmpty() && ttlMs > 0L) {
                val existingKey = findMatchingKey(root, normalizedProvider)
                if (existingKey != null && existingKey != normalizedProvider) {
                    root.remove(existingKey)
                }
                root.put(normalizedProvider, nowWallMs + ttlMs)
            }
            return root.toString()
        }

        fun removeActiveKeyExpiry(existingJson: String?, providerId: String?): String {
            if (providerId.isNullOrBlank()) return "{}"
            val root = runCatching {
                existingJson?.trim()?.takeIf { it.startsWith("{") }?.let(::JSONObject) ?: JSONObject()
            }.getOrDefault(JSONObject())
            findMatchingKey(root, providerId)?.let(root::remove)
            return root.toString()
        }

        fun readActiveKeyExpiries(
            existingJson: String?,
            nowWallMs: Long,
            ttlMs: Long = ACTIVE_KEY_TTL_MS,
        ): Map<String, Long> {
            val root = parseAndPruneActiveKeys(existingJson, nowWallMs, ttlMs)
            val result = LinkedHashMap<String, Long>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val expiresAt = root.optLong(key, 0L)
                if (expiresAt > nowWallMs) {
                    result[key] = expiresAt
                }
            }
            return result
        }

        fun remainingActiveMinutes(expiresAtWallMs: Long, nowWallMs: Long): Int? {
            val remainingMs = expiresAtWallMs - nowWallMs
            if (remainingMs <= 0L) return null
            return ((remainingMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        }

        private fun parseAndPruneActiveKeys(
            existingJson: String?,
            nowWallMs: Long,
            ttlMs: Long,
        ): JSONObject {
            val root = runCatching {
                existingJson?.trim()?.takeIf { it.startsWith("{") }?.let(::JSONObject) ?: JSONObject()
            }.getOrDefault(JSONObject())
            val maxValidFuture = ttlMs + CLOCK_SKEW_GUARD_MS
            val expired = mutableListOf<String>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val expiresAt = root.optLong(key, 0L)
                val remaining = expiresAt - nowWallMs
                if (expiresAt <= 0L || remaining <= 0L || remaining > maxValidFuture) {
                    expired += key
                }
            }
            expired.forEach(root::remove)
            return root
        }

        fun putPersistedPendingState(
            existingJson: String?,
            providerId: String,
            stateDigest: String,
            nowWallMs: Long,
            ttlMs: Long,
        ): String {
            val root = parseAndPrune(existingJson, nowWallMs, ttlMs)
            val normalizedProvider = providerId.trim()
            if (normalizedProvider.isNotEmpty() && stateDigest.isNotBlank()) {
                val existingKey = findMatchingKey(root, normalizedProvider)
                if (existingKey != null && existingKey != normalizedProvider) {
                    root.remove(existingKey)
                }
                root.put(
                    normalizedProvider,
                    JSONObject().apply {
                        put("digest", stateDigest)
                        put("created_at_ms", nowWallMs)
                    },
                )
            }
            return root.toString()
        }

        fun resolvePersistedPendingProvider(
            existingJson: String?,
            stateDigest: String,
            nowWallMs: Long,
            ttlMs: Long,
        ): Pair<String?, String> {
            val root = parseAndPrune(existingJson, nowWallMs, ttlMs)
            if (stateDigest.isBlank()) return null to root.toString()
            var matched: String? = null
            val keys = root.keys()
            while (keys.hasNext()) {
                val providerId = keys.next()
                val entry = root.optJSONObject(providerId) ?: continue
                val expectedDigest = entry.optString("digest").trim()
                if (expectedDigest.isNotBlank() && constantTimeEquals(expectedDigest, stateDigest)) {
                    matched = providerId
                    break
                }
            }
            return matched to root.toString()
        }

        fun removePersistedPendingState(existingJson: String?, providerId: String?): String {
            if (providerId.isNullOrBlank()) return "{}"
            val root = runCatching {
                existingJson?.trim()?.takeIf { it.startsWith("{") }?.let(::JSONObject) ?: JSONObject()
            }.getOrDefault(JSONObject())
            findMatchingKey(root, providerId)?.let(root::remove)
            return root.toString()
        }

        fun parseGrantCompletion(rawJson: String): GrantCompletionVerdict {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return GrantCompletionVerdict(completed = false)
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
                ?: return GrantCompletionVerdict(completed = false)
            val safeError = obj.optString("error")
                .ifBlank { obj.optString("error_message") }
                .trim()
                .takeIf(String::isNotBlank)
                ?.take(180)
            val status = obj.optString("status").trim().lowercase(Locale.ROOT)
            val completed = obj.optBoolean("success", false) || (
                safeError == null && (
                    obj.optBoolean("ok", false) ||
                        obj.optBoolean("completed", false) ||
                        status in SUCCESS_STATUSES
                    )
                )
            return GrantCompletionVerdict(completed = completed, errorMessage = safeError)
        }

        private fun parseAndPrune(existingJson: String?, nowWallMs: Long, ttlMs: Long): JSONObject {
            val root = runCatching {
                existingJson?.trim()?.takeIf { it.startsWith("{") }?.let(::JSONObject) ?: JSONObject()
            }.getOrDefault(JSONObject())
            val expired = mutableListOf<String>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val entry = root.optJSONObject(key)
                val createdAt = entry?.optLong("created_at_ms", 0L) ?: 0L
                val digest = entry?.optString("digest")?.trim().orEmpty()
                val ageMs = nowWallMs - createdAt
                if (digest.isBlank() || createdAt <= 0L || ageMs < 0L || ageMs >= ttlMs) {
                    expired += key
                }
            }
            expired.forEach(root::remove)
            return root
        }

        private fun findMatchingKey(root: JSONObject, providerId: String): String? {
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key.equals(providerId.trim(), ignoreCase = true)) return key
            }
            return null
        }

        private fun normalizeKey(providerId: String): String = providerId.trim().lowercase(Locale.ROOT)

        private fun constantTimeEquals(a: String, b: String): Boolean = MessageDigest.isEqual(
            a.toByteArray(StandardCharsets.US_ASCII),
            b.toByteArray(StandardCharsets.US_ASCII),
        )
    }
}
