package com.harmony.feature.downloads

import com.harmony.domain.library.discovery.TrackIdentity
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.PrepareOutcome
import java.io.File
import java.io.IOException
import kotlin.math.abs

/** Which provider result is the same recording as a catalog track, and what an engine failure means. */
internal object OnlineSourceMatch {
    /** YouTube Music intros/outros often differ by 4–8 s from studio FLAC masters. */
    const val LENGTH_TOLERANCE_MS = 8_000L

    /**
     * The provider result that is [track]'s recording: same lead artist,
     * base title and versions, and a length within [LENGTH_TOLERANCE_MS]
     * when both are known. An ISRC and a higher search score break ties.
     */
    fun pick(track: CatalogTrack, listed: List<SpotiFlacSearchCandidate>): SpotiFlacSearchCandidate? {
        val want = TrackIdentity.of(track.title, track.artists.firstOrNull().orEmpty())
        if (want.artist.isBlank() || want.title.isBlank()) return null
        return listed.filter { c ->
            val have = TrackIdentity.of(c.title, c.artist)
            have.artist == want.artist && have.title == want.title && have.versions == want.versions &&
                lengthAgrees(c.durationMs.takeIf { it > 0 }, track.durationMs)
        }.sortedWith(compareByDescending<SpotiFlacSearchCandidate> { it.isrc != null }.thenByDescending { it.matchScore })
            .firstOrNull()
    }

    /** The ordinary YouTube video that is [track]'s recording, by the same rules; its length must be known and agree. */
    fun pickVideo(track: CatalogTrack, listed: List<YouTubeVideo>): YouTubeVideo? {
        val want = TrackIdentity.of(track.title, track.artists.firstOrNull().orEmpty())
        if (want.artist.isBlank() || want.title.isBlank() || track.durationMs == null) return null
        return listed.firstOrNull { v ->
            val title = v.title.replace(VIDEO_LABEL, " ").trim()
            // "Artist - Title", or the title alone on the artist's own channel.
            val names = listOf(title to v.channel.removeSuffix(" - Topic"), title.substringAfter(" - ") to title.substringBefore(" - "))
            v.id != track.videoId && v.durationMs > 0 && lengthAgrees(v.durationMs, track.durationMs) && names.any { (name, artist) ->
                val have = TrackIdentity.of(name, artist)
                have.artist == want.artist && have.title == want.title && have.versions == want.versions
            }
        }
    }

    private val VIDEO_LABEL = Regex("[(\\[](official|lyrics?|audio|video|visuali[sz]er)\\b[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)

    fun lengthAgrees(actual: Long?, expected: Long?): Boolean =
        actual == null || expected == null || actual <= 0 || expected <= 0 || abs(actual - expected) <= LENGTH_TOLERANCE_MS

    fun outcomeOf(e: SpotiFlacException): PrepareOutcome = when (SpotiFlacFailures.kind(e.errorType, e.message)) {
        SpotiFlacFailureKind.VERIFICATION -> PrepareOutcome.NotVerified(
            "${e.provider ?: "the provider"} needs sign-in or verification",
            blocksQueue = !e.otherSourceCheckedTrack, retryAfterMs = e.retryAfterMs,
        )
        SpotiFlacFailureKind.NOT_FOUND -> PrepareOutcome.NotAvailable("no lossless copy at the providers")
        SpotiFlacFailureKind.RATE_LIMITED -> PrepareOutcome.TemporaryError(
            "sources temporarily busy, retrying automatically", e.retryAfterMs ?: 60_000,
            blocksQueue = !e.otherSourceCheckedTrack,
        )
        SpotiFlacFailureKind.TIMEOUT -> PrepareOutcome.TemporaryError("source timed out")
        SpotiFlacFailureKind.NO_NETWORK -> PrepareOutcome.TemporaryError("network")
        SpotiFlacFailureKind.INTEGRITY -> PrepareOutcome.RejectedAudio("the file failed its integrity check")
        SpotiFlacFailureKind.LOCAL -> PrepareOutcome.Held("storage on the phone")
        else -> PrepareOutcome.TemporaryError(e.errorType?.takeIf { it.isNotBlank() } ?: "download failed")
    }
}

/**
 * The online cache: prepared files under their video id, at most
 * [LIMIT_BYTES]. Room is made by deleting the least recently used files,
 * never one the queue holds.
 */
internal class OnlineCache(private val dir: File) {
    // Reserve the entire response before advertising a playable prefix to Media3.
    // Otherwise two parallel transfers can both fit at first and fail at the last byte.
    private val reservations = mutableMapOf<File, Long>()

    @Synchronized
    fun reserve(part: File, bytes: Long, inUse: Set<String>): Boolean {
        if (!makeRoom(bytes, inUse, part)) return false
        reservations[part] = bytes
        return true
    }

    @Synchronized
    fun release(part: File) { reservations.remove(part) }

    @Synchronized
    fun makeRoom(incoming: Long, inUse: Set<String>, replacing: File? = null): Boolean {
        require(incoming >= 0)
        if (incoming > LIMIT_BYTES) return false
        dir.mkdirs()
        val files = dir.listFiles { f ->
            f != replacing && f !in reservations && f.isFile && (f.extension in EXTENSIONS || f.extension == "part")
        }?.sortedBy { it.lastModified() } ?: return false
        var used = files.sumOf { it.length() } + reservations.filterKeys { it != replacing }.values.sum()
        val expired = System.currentTimeMillis() - PART_LIFETIME_MS
        for (f in files) {
            if (used <= LIMIT_BYTES - incoming && (f.extension != "part" || f.lastModified() >= expired)) continue
            if (f.name.substringBefore('.') in inUse) continue
            val size = f.length()
            if (f.delete()) {
                used -= size
                if (f.extension == "part") File(f.path + ".etag").delete()
            }
        }
        return used <= LIMIT_BYTES - incoming
    }

    /** Admission and publication share the lock across replaced/cancelled mix sessions. */
    @Synchronized
    fun store(staged: File, target: File, inUse: Set<String>): Boolean {
        if (!makeRoom(staged.length(), inUse, staged)) return false
        place(staged, target)
        reservations.remove(staged)
        return true
    }

    /** Publish only complete files. On another filesystem copy beside the
     * target first so a failed copy cannot destroy an existing recording. */
    fun place(staged: File, target: File) {
        val parent = target.parentFile ?: throw IOException("Missing online cache folder")
        if (!staged.isFile || staged.length() == 0L) throw IOException("No complete file to cache")
        if (!parent.mkdirs() && !parent.isDirectory) throw IOException("Could not open online cache")
        if (staged.renameTo(target)) return
        val part = File.createTempFile(target.name, ".part", parent)
        try {
            val expected = staged.length()
            val copied = staged.inputStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            if (copied != expected || copied == 0L || !part.renameTo(target)) {
                throw IOException("Could not publish the prepared file")
            }
            staged.delete()
        } finally {
            part.delete()
        }
    }

    /** Deletes every cached online song not currently in [inUse]; returns how many files were removed. */
    @Synchronized
    fun clearUnused(inUse: Set<String>): Int {
        val files = dir.listFiles { f -> f.isFile && (f.extension in EXTENSIONS || f.name.endsWith(".part") || f.name.endsWith(".part.etag")) } ?: return 0
        var removed = 0
        for (f in files) {
            val videoId = f.name.substringBefore('.')
            if (videoId in inUse || f in reservations || File(f.path.removeSuffix(".etag")) in reservations) continue
            if (f.delete()) removed++
        }
        return removed
    }

    companion object {
        private val EXTENSIONS = setOf("flac", "m4a", "mp3")
        private const val PART_LIFETIME_MS = 24 * 60 * 60 * 1000L
        const val LIMIT_BYTES = 1L * 1024 * 1024 * 1024
    }
}

/** One result of an ordinary YouTube search. */
internal data class YouTubeVideo(val id: String, val title: String, val channel: String, val durationMs: Long)
