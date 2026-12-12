package com.harmony.feature.downloads

import org.json.JSONObject

/** Shared across songs, scoped to a single source. The engine is free during the wait. */
internal class SpotiFlacSourceBackoff(private val now: () -> Long) {
    private val until = mutableMapOf<String, Long>()

    @Synchronized
    fun remainingMs(provider: String): Long = ((until[provider] ?: 0L) - now()).coerceAtLeast(0L)

    /** Called before releasing the source's transfer slot, also for parallel album work. */
    fun record(provider: String, response: JSONObject): Boolean {
        if (response.optBoolean("success") || response.optBoolean("cancelled")) return false
        val type = response.optString("error_type")
        val message = listOf("error", "error_message", "message").joinToString(" ") { response.optString(it) }
        if (SpotiFlacFailures.kind(type, message) != SpotiFlacFailureKind.RATE_LIMITED) return false
        val seconds = SpotiFlacFailures.retryAfterSeconds(
            advertised = response.optLong("retry_after_seconds"),
            retryOrdinal = 0,
            fallbackSeconds = 60,
            minSeconds = 5,
            maxSeconds = 600,
        )
        synchronized(this) {
            until[provider] = maxOf(until[provider] ?: 0L, now() + seconds * 1000)
        }
        return true
    }

    /** Return the first retry available to this plan, even if a later service just said "not found". */
    fun failure(delayed: Set<String>, checkedTrack: Boolean, diagnostics: String? = null): SpotiFlacException? {
        val (provider, remaining) = delayed.map { it to remainingMs(it) }.minByOrNull { it.second } ?: return null
        return SpotiFlacException(
            "The source is temporarily busy. Harmony will try again shortly.",
            errorType = "rate_limit",
            provider = provider,
            retryAfterMs = remaining.coerceAtLeast(1_000L),
            otherSourceCheckedTrack = checkedTrack,
            technicalDetails = diagnostics,
        )
    }
}
