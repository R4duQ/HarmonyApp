package com.harmony.feature.downloads

/**
 * How many album tracks may download at once, right now.
 *
 * One, unless all of this holds: parallel album downloads are on (Settings;
 * on by default), the runtime can take the provider from each request (so
 * two downloads do not share a route), nothing is playing, and no source has
 * said lately that it is asked too often. Playback, on the phone or sent to
 * another device, always comes first: while music plays the album goes back
 * to one track at a time, and the next one starts only when the others are done.
 *
 * Measured against a simulated provider with Mornye's own runtime (an album
 * of ten 30 MB tracks): 102 s one at a time, 51 s two, 41 s three where the
 * server paces each connection; 27 s against 25 s where one connection
 * already fills the link.
 */
internal object SpotiFlacParallelPolicy {
    /** Never more than this, whatever a runtime or a provider would allow. */
    const val MOST_JOBS = 3

    fun jobs(on: Boolean, runtimeJobs: Int, playing: Boolean, rateLimited: Boolean = false): Int =
        if (!on || runtimeJobs < 2 || playing || rateLimited) 1 else minOf(MOST_JOBS, runtimeJobs)

    /**
     * How many downloads one provider takes at once: what its package declares
     * (Tidal: 2; the others leave the runtime's 3), never more than [MOST_JOBS].
     */
    fun perProvider(providerId: String): Int = when (providerId) {
        "tidal-web" -> 2
        else -> 3
    }.coerceAtMost(MOST_JOBS)

    /** How long after a source says it is asked too often an album stays at one track at a time. */
    const val RATE_LIMIT_CALM_MS = 10 * 60_000L
}
