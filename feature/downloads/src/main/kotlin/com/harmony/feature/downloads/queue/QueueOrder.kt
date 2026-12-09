package com.harmony.feature.downloads.queue

/**
 * Which queued song goes next (11-download-rules.md R9): songs asked for on
 * their own before songs in a group (a playlist), each in the order they were
 * asked for; a group's songs in the group's order.
 */
object QueueOrder {
    sealed interface Next {
        data class Run(val job: DownloadJob) : Next

        /** Everything left is slowed down until [atMs]. */
        data class Wait(val atMs: Long) : Next

        /** What is left waits for the network. */
        data object Offline : Next

        /** Nothing left that Harmony can do by itself. */
        data object Nothing : Next
    }

    /**
     * [queued]: the jobs in the queue. [checkPending]: a source wants a check
     * in the browser, so songs from the lossless sources wait for it rather
     * than fail the same way (R13). [offline]: jobs that found no network in
     * this run; they wait for the worker's next run, when it is back.
     */
    fun next(queued: List<DownloadJob>, nowMs: Long, checkPending: Boolean, offline: Set<Long> = emptySet()): Next {
        val candidates = queued.filter { it.state == DownloadJobState.QUEUED && !(checkPending && usesLosslessSources(it.kind)) }
        val ready = candidates.filter { it.notBefore <= nowMs && it.id !in offline }
        ready.minWithOrNull(order)?.let { return Next.Run(it) }
        candidates.filter { it.notBefore > nowMs && it.id !in offline }.minOfOrNull { it.notBefore }?.let { return Next.Wait(it) }
        return if (candidates.any { it.id in offline }) Next.Offline else Next.Nothing
    }

    fun usesLosslessSources(kind: DownloadJobKind): Boolean =
        kind == DownloadJobKind.AUTO || kind == DownloadJobKind.LOSSLESS || kind == DownloadJobKind.ATMOS

    private val order: Comparator<DownloadJob> = compareBy<DownloadJob>(
        { if (it.groupId == null) 0 else 1 },
        { if (it.groupId == null) it.createdAt else it.groupId },
        { it.position },
        { it.createdAt },
        { it.id },
    )
}
