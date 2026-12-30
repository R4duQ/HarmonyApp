package com.harmony.core.remote

/** A phone linked to this computer: what it plays, as it last said, and when. */
data class LinkedPhone(
    val token: String,
    val nowPlaying: PhoneNowPlaying,
    /** When [nowPlaying] arrived, by [PhoneLinks]' clock. */
    val receivedAt: Long,
) {
    val phoneName: String get() = nowPlaying.phoneName

    /** Where the song is at [now]: from the last word, moving on while it plays. */
    fun positionAt(now: Long): Long {
        val np = nowPlaying
        val moved = if (np.playing) (now - receivedAt).coerceAtLeast(0) else 0
        val at = np.positionMs + moved
        return if (np.durationMs > 0) at.coerceAtMost(np.durationMs) else at
    }
}

/**
 * The computer's half of the phone link ([PhoneLinkPaths]): which phone is
 * linked and what it plays, and the presses on this computer waiting for it.
 *
 * One phone is shown at a time: the last one to say what it plays. It counts
 * as gone after [goneAfterMs] without a word (a state, or a commands request
 * held or ending). A press waits for the phone at most [commandTtlMs]: one
 * that arrives later than that (the phone was away) is dropped, so a phone
 * coming back doesn't suddenly skip three songs.
 *
 * Thread-safe; [commands] blocks while it waits, outside any other lock.
 */
class PhoneLinks(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val goneAfterMs: Long = GONE_AFTER_MS,
    private val commandTtlMs: Long = COMMAND_TTL_MS,
    private val log: (String) -> Unit = {},
    /** The linked phone changed (a new state, gone): called outside the lock. */
    private val onChange: (LinkedPhone?) -> Unit = {},
) {
    private val lock = Object()
    private var current: LinkedPhone? = null
    private var lastSeen = 0L
    /** Goes on from the clock: after a restart here, a phone still asking from its old mark gets the new presses. */
    private var seq = System.currentTimeMillis()
    private val pending = ArrayDeque<Pair<LinkCommand, Long>>()
    private var notifying = false
    private var pendingNotify = false

    /** The linked phone now, or null. */
    val linked: LinkedPhone? get() = synchronized(lock) { current }

    /** The phone of [token] says what it plays. */
    fun state(token: String, nowPlaying: PhoneNowPlaying) {
        val now = clock()
        synchronized(lock) {
            val before = current
            if (before == null || before.token != token) {
                log("link: ${nowPlaying.phoneName} linked")
                // A different phone: the presses meant for the other one aren't for it.
                pending.clear()
            }
            current = LinkedPhone(token, nowPlaying, now)
            lastSeen = now
            pendingNotify = true
            lock.notifyAll()
        }
        drainChanges()
    }

    /**
     * The presses after [after] for the phone of [token], waiting up to
     * [waitMs] for one. [after] below 0 (the phone just linked) gets none and
     * only the mark to ask from, so nothing pressed before it linked runs.
     */
    fun commands(token: String, after: Long, waitMs: Long): LinkCommands {
        val wait = waitMs.coerceIn(0, PhoneLinkPaths.MAX_WAIT_MS)
        synchronized(lock) {
            val start = clock()
            var wasCurrent = current?.token == token
            if (wasCurrent) lastSeen = start
            if (after < 0) return LinkCommands(emptyList(), seq)
            while (true) {
                val now = clock()
                drop(now)
                val isCurrent = current?.token == token
                if (isCurrent) {
                    wasCurrent = true
                    val due = pending.map { it.first }.filter { it.seq > after }
                    if (due.isNotEmpty()) return LinkCommands(due, due.last().seq).also { lastSeen = clock() }
                } else if (wasCurrent) {
                    return LinkCommands(emptyList(), seq)
                }
                val left = wait - (now - start)
                if (left <= 0) {
                    if (isCurrent) lastSeen = now
                    return LinkCommands(emptyList(), seq)
                }
                try {
                    lock.wait(left.coerceAtLeast(1))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return LinkCommands(emptyList(), seq)
                }
            }
        }
    }

    /** The phone of [token] stopped linking. */
    fun end(token: String) {
        val ended = synchronized(lock) {
            if (current?.token != token) return
            log("link: ${current?.phoneName} let go")
            current = null
            pending.clear()
            pendingNotify = true
            lock.notifyAll()
            true
        }
        if (ended) drainChanges()
    }

    /**
     * Pressed on this computer: queued for the linked phone. False when no
     * phone is linked (nothing to send it to).
     */
    fun send(
        action: LinkAction,
        positionMs: Long? = null,
        songIds: List<Long> = emptyList(),
        index: Int? = null,
        volume: Float? = null,
    ): Boolean = synchronized(lock) {
        if (current == null) return false
        val now = clock()
        drop(now)
        // Coalesce rapid slider drags into the latest volume value.
        if (action == LinkAction.VOLUME) {
            pending.removeAll { it.first.action == LinkAction.VOLUME }
        }
        seq += 1
        pending.addLast(LinkCommand(seq, action, positionMs, songIds.take(MAX_SONGS), index, volume?.coerceIn(0f, 1f)) to now)
        while (pending.size > MAX_PENDING) pending.removeFirst()
        lock.notifyAll()
        true
    }

    /** About once a second: a phone silent for too long is let go. */
    fun tick() {
        val gone = synchronized(lock) {
            val c = current ?: return
            val now = clock()
            drop(now)
            if (now - lastSeen < goneAfterMs) return
            log("link: ${c.phoneName} silent ${now - lastSeen} ms, gone")
            current = null
            pending.clear()
            pendingNotify = true
            lock.notifyAll()
            true
        }
        if (gone) drainChanges()
    }

    private fun drainChanges() {
        var next: LinkedPhone?
        synchronized(lock) {
            if (notifying || !pendingNotify) return
            notifying = true
            pendingNotify = false
            next = current
        }
        while (true) {
            var delivered = false
            try {
                onChange(next)
                delivered = true
            } finally {
                val more = synchronized(lock) {
                    if (delivered && pendingNotify) {
                        pendingNotify = false
                        next = current
                        true
                    } else {
                        notifying = false
                        false
                    }
                }
                if (!more) return
            }
        }
    }

    /** The phone of [token] was forgotten here. */
    fun forgotten(token: String) = end(token)

    private fun drop(now: Long) {
        while (pending.isNotEmpty() && now - pending.first().second > commandTtlMs) pending.removeFirst()
    }

    companion object {
        /** A linked phone heard from less often than this is gone (it speaks every few seconds). */
        const val GONE_AFTER_MS = 9_000L
        /** A press older than this isn't sent any more. */
        const val COMMAND_TTL_MS = 8_000L
        const val MAX_PENDING = 32
        /** The most songs one command carries (an album, a long list: the phone plays from these). */
        const val MAX_SONGS = 2_000
    }
}
