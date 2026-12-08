package com.harmony.feature.downloads.queue

/**
 * The queue's songs a screen follows, with what the screen needs to show each
 * ([T]). The queue's events arrive for every song; a screen learns a song's id
 * only once it is in the table, and the worker may already have ended it by
 * then (a song the library has ends in milliseconds). So an ending event for a
 * song nobody follows yet is kept, and handed over when the screen follows it,
 * if it came after [mark]. Steps are not kept: the next one says as much.
 *
 * One thread only (the screen's): not synchronised.
 */
class FollowedJobs<T>(private val keep: Int = 32) {
    private var seq = 0L
    private val followed = HashMap<Long, T>()
    private val early = LinkedHashMap<Long, Pair<Long, DownloadProgressBus.Event>>()

    /** Taken before a song is queued: what ends after it is that song's. */
    fun mark(): Long = seq

    /** Follows [id]; returns how it already ended, if it did after [since]. */
    fun follow(id: Long, tag: T, since: Long = seq): DownloadProgressBus.Event? {
        followed[id] = tag
        val (at, event) = early.remove(id) ?: return null
        return event.takeIf { at > since }
    }

    /** The tag of the song [event] is about, or null when nobody follows it. */
    fun route(event: DownloadProgressBus.Event): T? {
        seq++
        val tag = followed[event.jobId]
        if (tag == null) {
            if (event !is DownloadProgressBus.Event.Step) {
                early.remove(event.jobId)
                early[event.jobId] = seq to event
                while (early.size > keep) early.remove(early.keys.first())
            }
            return null
        }
        if (ends(event)) followed.remove(event.jobId)
        return tag
    }

    fun tag(id: Long): T? = followed[id]

    fun ids(): Set<Long> = followed.keys.toSet()

    fun forget(id: Long) {
        followed.remove(id)
    }

    private fun ends(event: DownloadProgressBus.Event) =
        event is DownloadProgressBus.Event.Saved ||
            event is DownloadProgressBus.Event.Owned ||
            event is DownloadProgressBus.Event.Cancelled
}
