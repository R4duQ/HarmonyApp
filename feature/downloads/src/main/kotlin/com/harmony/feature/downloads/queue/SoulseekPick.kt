package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.SoulseekSearchCandidate

/**
 * Which Soulseek peers a song is asked from, and in what order.
 *
 * One copy of what Get music (DownloadsViewModel) and the Spotify import each
 * did their own way. Albums and Discover keep their stricter pick (score 80,
 * duration check) in their workers.
 */
object SoulseekPick {
    /** How many peers one song is tried from before giving up. */
    const val MAX_SOURCES = 10

    /** Below this a match is too far from the song to take. */
    const val MIN_SCORE = 65

    /** How many of them are connected to at once, before the first request. */
    const val PRECONNECT = 3

    /** Rank for a queue that answered without a place: after every known place. */
    private const val UNKNOWN_QUEUE_PLACE_RANK = Int.MAX_VALUE / 2

    /**
     * Sources close to the best match, fastest first. "Best" is not the highest
     * sample rate at any cost: search ranking already protects the title, so
     * among close matches a free slot, a short queue and the peer's speed win.
     */
    fun fastest(results: List<SoulseekSearchCandidate>, strict: Boolean = false): List<SoulseekSearchCandidate> {
        if (results.isEmpty()) return emptyList()
        val bestMatch = results.maxOf { it.score }
        val safeMinimum = maxOf(MIN_SCORE, bestMatch - 10)
        // Strict: a download nobody watches (a playlist, the queue) never takes a
        // weak match. Otherwise the listener's own visible results all stay in play.
        val safePool = results.filter { it.score >= safeMinimum }.ifEmpty { if (strict) emptyList() else results }
        return safePool.sortedWith(
            compareByDescending<SoulseekSearchCandidate> { it.freeUploadSlot }
                .thenBy { it.queueLength.coerceAtLeast(0) }
                .thenByDescending { it.averageSpeedBytesPerSecond }
                .thenByDescending { it.score },
        )
    }

    /**
     * The peers to try, in order, one file per peer: [chosen] first when the
     * listener tapped one (an explicit choice is never overridden), then the
     * fastest of the rest. [strict] (the default when nothing was tapped)
     * leaves out matches below [MIN_SCORE] even when they are all there is.
     */
    fun attemptOrder(
        results: List<SoulseekSearchCandidate>,
        chosen: SoulseekSearchCandidate? = null,
        max: Int = MAX_SOURCES,
        strict: Boolean = chosen == null,
    ): List<SoulseekSearchCandidate> = buildList {
        chosen?.let(::add)
        fastest(results, strict)
            .asSequence()
            .filterNot { chosen != null && it.id == chosen.id }
            .filterNot { other -> any { it.username.equals(other.username, ignoreCase = true) } }
            .take((max - size).coerceAtLeast(0))
            .forEach(::add)
    }

    /**
     * [attempts] with the peer that won the connection race moved to second.
     * The race is about latency and knows nothing about which file was wanted,
     * so it never takes first place from [attempts]' head.
     */
    fun withRaceWinner(
        attempts: List<SoulseekSearchCandidate>,
        winner: SoulseekSearchCandidate?,
    ): List<SoulseekSearchCandidate> {
        val first = attempts.firstOrNull() ?: return emptyList()
        if (winner == null || winner.id == first.id) return attempts
        return buildList {
            add(first)
            add(winner)
            attempts.drop(1).filterNot { it.id == winner.id }.forEach(::add)
        }
    }

    /**
     * Of the peers that queued us, the one to wait for: the shallowest known
     * place, then any that answered without one. Null when nobody queued us.
     */
    fun patientTarget(
        queued: Collection<Pair<SoulseekSearchCandidate, Int>>,
    ): Pair<SoulseekSearchCandidate, Int>? = queued.minByOrNull { (_, place) ->
        if (place > 0) place else UNKNOWN_QUEUE_PLACE_RANK
    }
}
