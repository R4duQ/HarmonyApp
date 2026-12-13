package com.harmony.feature.downloads

/** The order the sources are asked in for one download, and which failures earn a source another turn. */
internal object SpotiFlacProviderOrder {
    /**
     * [order] as it is, but a source known to be waiting for a browser check goes
     * last: asking it first costs seconds per song and always ends in the same check.
     * It is still asked, so its check shows when no other source has the song.
     */
    fun checksLast(order: List<String>, awaitingCheck: Set<String>): List<String> =
        order.sortedBy { provider -> awaitingCheck.any { it.equals(provider, ignoreCase = true) } }

    /** The source took too long to find the stream (not "the song is missing"): another try can work. */
    fun isSlowStream(errorType: String): Boolean = errorType == "timeout" || errorType == "provider_timeout"
}
