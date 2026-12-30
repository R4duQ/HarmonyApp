package com.harmony.core.remote

import java.io.IOException
import java.util.EnumMap
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * What the phone still has to tell the computer. One of each kind waits, the
 * newest: ten steps of the volume slider or five quick nexts don't queue up
 * behind each other. One that doesn't get through (a Wi-Fi hiccup) is tried
 * again until it does, something newer replaces it, or [close]: a pause
 * pressed during the hiccup still pauses the music.
 *
 * Everything runs on [net], one at a time, so what the caller runs there
 * itself (letting go of the computer) comes after what is already on its way.
 */
class RemoteCommands(
    private val net: ScheduledExecutorService,
    /** One arrived, or was given up as refused. */
    private val onDone: () -> Unit = {},
    private val onFailure: (ConnectClient, Exception) -> Unit = { _, _ -> },
) {
    /** In the order they are sent. A [PLAY] says all that [SEEK], [PLAYING] and [FOLLOW_UP] do, so it replaces them. */
    enum class Kind { PLAY, SEEK, PLAYING, VOLUME, FOLLOW_UP }

    private class Command(val kind: Kind, val client: ConnectClient, val call: (ConnectClient) -> Unit) {
        var failed = false
    }

    private val waiting = EnumMap<Kind, Command>(Kind::class.java)
    private var running: Command? = null
    private var next: ScheduledFuture<*>? = null
    private var failures = 0
    private var changes = 0L
    private var open = false

    /** Something the computer doesn't know yet (a new "up next" apart): its status is from before that. */
    val pending: Boolean @Synchronized get() = waiting.keys.any { it != Kind.FOLLOW_UP } || running.let { it != null && it.kind != Kind.FOLLOW_UP }

    /** Moves on whenever a command is given or done: a status asked for before and read after is out of date. */
    val stamp: Long @Synchronized get() = changes

    /** A session begins: nothing of the one before is left. */
    @Synchronized
    fun open() {
        close()
        open = true
    }

    /** Ignored after [close]. */
    @Synchronized
    fun send(kind: Kind, client: ConnectClient, call: (ConnectClient) -> Unit) {
        if (!open) return
        if (kind == Kind.PLAY) listOf(Kind.SEEK, Kind.PLAYING, Kind.FOLLOW_UP).forEach(waiting::remove)
        waiting[kind] = Command(kind, client, call)
        if (kind != Kind.FOLLOW_UP) changes++
        schedule(0)
    }

    /** The computer plays the song it was told to: a play whose answer got lost isn't sent again (it would start over). */
    @Synchronized
    fun playArrived() {
        if (waiting[Kind.PLAY]?.failed == true) waiting.remove(Kind.PLAY)
    }

    /** Forgets what is waiting and takes nothing more (the session ends). What is on its way right now still finishes, on [net]. */
    @Synchronized
    fun close() {
        open = false
        waiting.clear()
        running = null
        failures = 0
        changes++
    }

    private fun schedule(delayMs: Long) {
        next?.cancel(false)
        next = net.schedule(::step, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun step() {
        val command = synchronized(this) {
            val first = waiting.values.firstOrNull() ?: return
            waiting.remove(first.kind)
            running = first
            first
        }
        val error = try {
            command.call(command.client)
            null
        } catch (e: Exception) {
            e
        }
        synchronized(this) {
            // Not ours any more after a close().
            if (running !== command) {
                if (waiting.isNotEmpty()) schedule(0)
                return
            }
            running = null
            if (command.kind != Kind.FOLLOW_UP) changes++
            if (error == null) {
                failures = 0
            } else if (error.mayPass()) {
                failures++
                command.failed = true
                val replaced = command.kind in waiting || command.kind != Kind.VOLUME && Kind.PLAY in waiting
                if (!replaced) waiting[command.kind] = command
            }
            if (waiting.isNotEmpty()) schedule(if (failures == 0) 0 else (RETRY_MS shl (failures - 1).coerceAtMost(2)))
        }
        if (error != null) onFailure(command.client, error)
        if (error == null || !error.mayPass()) onDone()
    }

    /** Whether trying again can help: not when the computer answered and said no. */
    private fun Exception.mayPass() =
        this is IOException && this !is ConnectRefused && this !is ConnectSessionEnded && message?.startsWith("HTTP 4") != true

    private companion object {
        const val RETRY_MS = 500L
    }
}
