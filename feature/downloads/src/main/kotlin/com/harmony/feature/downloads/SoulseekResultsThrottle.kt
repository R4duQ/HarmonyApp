package com.harmony.feature.downloads

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Peers answer a search one by one, sometimes hundreds a second; re-ranking
 * and redrawing the list for each would keep the screen busy for nothing.
 * The list is published at most once per [intervalMs]; an answer held back
 * is published by the next [flush] (the search's own poll), so nothing is lost.
 */
internal class SoulseekResultsThrottle(private val intervalMs: Long) {
    private val lastPublishedAt = AtomicLong(Long.MIN_VALUE / 2)
    private val heldBack = AtomicBoolean(false)

    /** True: publish now. False: remembered for [flush]. */
    fun offer(now: Long): Boolean {
        val last = lastPublishedAt.get()
        if (now - last >= intervalMs && lastPublishedAt.compareAndSet(last, now)) {
            heldBack.set(false)
            return true
        }
        heldBack.set(true)
        return false
    }

    /** True when an answer was held back since the last publish: publish it now. */
    fun flush(now: Long): Boolean {
        if (!heldBack.getAndSet(false)) return false
        lastPublishedAt.set(now)
        return true
    }
}
