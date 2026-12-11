package com.harmony.domain.online

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Answers kept for a while, and one request per key at a time: callers
 * asking for a key already being loaded wait for that load instead of
 * asking again. Only what [load] returns with a TTL is kept (a failure is
 * returned with ttl 0 and asked again next time).
 */
class ExpiringCache<K : Any, V>(
    private val capacity: Int,
    private val now: () -> Long,
) {
    private class Entry<V>(val value: V, val until: Long)

    private sealed interface InFlightResult<out V> {
        class Value<V>(val value: V) : InFlightResult<V>
        class Failure(val error: Throwable) : InFlightResult<Nothing>
        data object OwnerCancelled : InFlightResult<Nothing>
    }

    private val lock = Mutex()
    private val entries = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?) = size > capacity
    }
    private val inFlight = HashMap<K, CompletableDeferred<InFlightResult<V>>>()
    private val loadCount = AtomicInteger(0)

    /** How many loads ran (not served from memory or shared): for tests and diagnostics. */
    val loads: Int get() = loadCount.get()

    suspend fun get(key: K): V? = lock.withLock { fresh(key) }

    /** The kept answer, or [load]'s; [load] returns the value and how long to keep it (0: not kept). */
    suspend fun getOrLoad(key: K, load: suspend () -> Pair<V, Long>): V {
        while (true) {
            var mine: CompletableDeferred<InFlightResult<V>>? = null
            val waiting = lock.withLock {
                fresh(key)?.let { return it }
                inFlight[key] ?: CompletableDeferred<InFlightResult<V>>().also {
                    mine = it
                    inFlight[key] = it
                }
            }
            val owner = mine
            if (owner == null) {
                when (val result = waiting.await()) {
                    is InFlightResult.Value -> return result.value
                    is InFlightResult.Failure -> throw result.error
                    InFlightResult.OwnerCancelled -> continue
                }
            }
            var removed = false
            var outcome: InFlightResult<V> = InFlightResult.OwnerCancelled
            try {
                loadCount.incrementAndGet()
                val (value, ttl) = load()
                withContext(NonCancellable) {
                    lock.withLock {
                        try {
                            if (ttl > 0) entries[key] = Entry(value, now() + ttl)
                        } finally {
                            if (inFlight[key] === owner) inFlight.remove(key)
                            removed = true
                        }
                    }
                }
                outcome = InFlightResult.Value(value)
                owner.complete(outcome)
                return value
            } catch (e: CancellationException) {
                outcome = InFlightResult.OwnerCancelled
                throw e
            } catch (t: Throwable) {
                outcome = InFlightResult.Failure(t)
                throw t
            } finally {
                if (!removed) {
                    withContext(NonCancellable) {
                        lock.withLock {
                            if (inFlight[key] === owner) inFlight.remove(key)
                        }
                    }
                }
                if (!owner.isCompleted) {
                    owner.complete(outcome)
                }
            }
        }
    }

    suspend fun clear() = lock.withLock { entries.clear() }

    private fun fresh(key: K): V? {
        val entry = entries[key] ?: return null
        if (now() >= entry.until) {
            entries.remove(key)
            return null
        }
        return entry.value
    }
}
