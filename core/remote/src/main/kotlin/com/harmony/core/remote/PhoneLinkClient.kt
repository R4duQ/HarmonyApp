package com.harmony.core.remote

import com.harmony.core.remote.queue.Backoff
import java.io.IOException

/**
 * The phone's half of the phone link ([PhoneLinkPaths]), to one computer.
 * Two threads, as the queue link has them:
 *
 *  - the sender posts what the phone plays as soon as it changes ([poke]),
 *    and again every [heartbeatMs] so the computer's clock stays right and it
 *    knows the phone is there;
 *  - the poller holds a commands request open, so a press on the computer is
 *    done here at once ([onCommand], in order, each once).
 *
 * On a failure each side backs off and tries again ([State.RECONNECTING]);
 * after [giveUpAfterMs] of failing the link stops ([State.LOST]) for whoever
 * runs it to look for the computer again. A computer that refuses this phone
 * ([State.REFUSED]) or doesn't offer the link ([State.UNSUPPORTED]) stops it
 * for good. [close] lets the computer know, when it can be reached.
 */
class PhoneLinkClient(
    private val client: ConnectClient,
    /** What the phone plays now; null: nothing to show. Called on the sender thread. */
    private val snapshot: () -> PhoneNowPlaying?,
    /** A press on the computer. Called on the poller thread, in order. */
    private val onCommand: (LinkCommand) -> Unit,
    private val onState: (State) -> Unit = {},
    private val heartbeatMs: Long = HEARTBEAT_MS,
    private val waitMs: Long = PhoneLinkPaths.MAX_WAIT_MS,
    private val giveUpAfterMs: Long = GIVE_UP_AFTER_MS,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    enum class State { CONNECTING, LINKED, RECONNECTING, LOST, REFUSED, UNSUPPORTED, CLOSED }

    private val lock = Object()
    @Volatile private var closed = false
    @Volatile var state: State = State.CONNECTING
        private set
    private var poked = true
    private var failingSince = 0L
    private var sender: Thread? = null
    private var poller: Thread? = null

    fun start(): PhoneLinkClient {
        sender = Thread({ sendLoop() }, "harmony-link-send").apply { isDaemon = true; start() }
        poller = Thread({ pollLoop() }, "harmony-link-poll").apply { isDaemon = true; start() }
        return this
    }

    /** What the phone plays changed: tell the computer now. */
    fun poke() = synchronized(lock) {
        poked = true
        lock.notifyAll()
    }

    private fun sendLoop() {
        val backoff = Backoff(capMs = 4_000)
        var lastSent: PhoneNowPlaying? = null
        var lastAt = 0L
        while (!closed) {
            synchronized(lock) {
                val due = lastAt + heartbeatMs - now()
                if (!poked && due > 0) lock.wait(due)
                poked = false
            }
            if (closed) break
            val np = snapshot() ?: continue
            // A heartbeat goes even when nothing changed; a change goes at once.
            if (np == lastSent && now() - lastAt < heartbeatMs) continue
            try {
                client.linkState(np)
                lastSent = np
                lastAt = now()
                ok()
                backoff.reset()
            } catch (e: Exception) {
                if (!failed(e)) break
                sleep(backoff.next())
                poke()
            }
        }
    }

    private fun pollLoop() {
        val backoff = Backoff(capMs = 4_000)
        var mark = -1L
        while (!closed) {
            try {
                val answer = client.linkCommands(mark, if (mark < 0) 0 else waitMs)
                if (closed) break
                ok()
                backoff.reset()
                answer.commands.filter { it.seq > mark }.forEach { c ->
                    log("link: ${c.action.name.lowercase()}${c.positionMs?.let { " $it ms" } ?: ""}")
                    runCatching { onCommand(c) }
                }
                mark = answer.latest
            } catch (e: Exception) {
                if (!failed(e)) break
                // Come back from where the computer is now: presses made meanwhile have waited there.
                sleep(backoff.next())
            }
        }
    }

    private fun ok() = synchronized(lock) {
        failingSince = 0L
        set(State.LINKED)
    }

    /** False when the link is over (refused, unsupported, given up, closed). */
    private fun failed(e: Exception): Boolean {
        if (closed) return false
        val http = (e as? IOException)?.message.orEmpty()
        return synchronized(lock) {
            when {
                e is ConnectRefused -> { set(State.REFUSED); closed = true; lock.notifyAll(); false }
                http.startsWith("HTTP 404") -> { set(State.UNSUPPORTED); closed = true; lock.notifyAll(); false }
                else -> {
                    val t = now()
                    if (failingSince == 0L) failingSince = t
                    if (t - failingSince >= giveUpAfterMs) {
                        log("link: no answer for ${t - failingSince} ms, giving up (${e.message})")
                        set(State.LOST); closed = true; lock.notifyAll(); false
                    } else {
                        set(State.RECONNECTING); true
                    }
                }
            }
        }
    }

    private fun set(s: State) {
        if (state == s || state == State.CLOSED) return
        state = s
        onState(s)
    }

    private fun sleep(ms: Long) = synchronized(lock) { if (!closed) lock.wait(ms) }

    private fun now() = System.nanoTime() / 1_000_000

    /** Stops both threads and tells the computer (best effort, off the caller's thread). */
    override fun close() {
        val was = synchronized(lock) {
            if (closed && state == State.CLOSED) return
            val before = state
            closed = true
            lock.notifyAll()
            before
        }
        if (was == State.LINKED || was == State.RECONNECTING || was == State.CONNECTING) {
            Thread({ client.linkEnd() }, "harmony-link-end").apply { isDaemon = true; start() }
        }
        synchronized(lock) { set(State.CLOSED) }
    }

    companion object {
        /** How often the phone says what it plays when nothing changes. */
        const val HEARTBEAT_MS = 4_000L
        /** How long the computer may stay out of reach before the phone looks for it again. */
        const val GIVE_UP_AFTER_MS = 20_000L
    }
}
