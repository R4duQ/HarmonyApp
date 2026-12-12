package com.harmony.feature.downloads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The direct and the indirect connection to a peer race; the first one wins
 * and every other socket is closed, including one that lands after the race
 * gave up (nobody would ever read or close it otherwise).
 */
internal class FirstConnection<T : Any>(private val close: (T) -> Unit) {
    private val winner = CompletableDeferred<T>()

    /** The first offer wins; any later one is closed. */
    fun offer(connection: T) {
        if (!winner.complete(connection)) runCatching { close(connection) }
    }

    /** The winner, or null after [timeoutMs]; a connection offered after that is closed. */
    suspend fun await(timeoutMs: Long): T? =
        withTimeoutOrNull(timeoutMs) { winner.await() } ?: run {
            // One may have won between the timeout and here: nobody will use it now.
            if (!winner.completeExceptionally(CancellationException("No longer wanted"))) runCatching { close(winner.getCompleted()) }
            null
        }

    companion object {
        /**
         * A pending connection that is no longer wanted: cancelled, or closed if it
         * already arrived, unless it is the one [kept] (it may be the winner).
         */
        fun <T : Any> discard(pending: CompletableDeferred<T>?, kept: T?, close: (T) -> Unit) {
            if (pending == null || pending.completeExceptionally(CancellationException("No longer wanted"))) return
            val arrived = runCatching { pending.getCompleted() }.getOrNull() ?: return
            if (arrived !== kept) runCatching { close(arrived) }
        }
    }
}
