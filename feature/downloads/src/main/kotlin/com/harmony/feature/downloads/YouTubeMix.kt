package com.harmony.feature.downloads

import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.PreparedAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * YouTube's own AAC of the recommended recording, played as it comes and never converted.
 * It comes at a listener's pace: YouTube refuses the rest of a song that is taken all at once.
 * When it refuses anyway, [spare] (yt-dlp) brings the same file and the song goes on from where it was.
 */
internal class YouTubeMix(
    private val cache: OnlineCache,
    private val inUse: () -> Set<String>,
    private val blocked: suspend (OnlineFetches.Fetch) -> PrepareOutcome?,
    private val spare: suspend (videoId: String) -> File,
    private val web: YouTubeWeb = NewPipeWeb,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Known(val link: YouTubeWeb.Link, val at: Long)

    /** By the recommended video. Gone with the app: an address is good for hours only. */
    private val links = ConcurrentHashMap<String, Known>()

    suspend fun download(fetch: OnlineFetches.Fetch): PrepareOutcome {
        blocked(fetch)?.let { return it }
        val directory = fetch.request.target.parentFile ?: return PrepareOutcome.Held("missing cache directory")
        if (!directory.mkdirs() && !directory.isDirectory) return PrepareOutcome.Held("could not open the online cache")
        return try {
            transfer(fetch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Refused) {
            e.outcome
        } catch (e: HarmonyDownloadException) {
            YouTubeAudio.mixOutcome(e.technicalDetails.orEmpty())
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            PrepareOutcome.TemporaryError("YouTube did not answer")
        } finally {
            cache.release(fetch.part)
        }
    }

    private suspend fun transfer(fetch: OnlineFetches.Fetch): PrepareOutcome {
        val part = fetch.part
        val id = fetch.request.track.videoId
        // The size of the file the part belongs to: only the same file can be continued.
        val sizeFile = File(part.path + ".etag")
        var size = sizeFile.takeIf { part.isFile && it.isFile }?.readText()?.toLongOrNull()?.takeIf { part.length() <= it }
        if (size == null) startAgain(fetch, sizeFile)
        // A computer takes whole files only, and someone is waiting: yt-dlp is quicker at that.
        if (fetch.purpose == OnlineFetches.Purpose.PLAY && !fetch.earlyRequested) return bySpare(fetch, id, size, sizeFile)

        var link = links[id]?.takeIf { now() - it.at < LINK_MS }?.link ?: try {
            find(fetch)
        } catch (_: Unreadable) {
            return bySpare(fetch, id, size, sizeFile)
        }
        var asked = 1
        size?.let { fetch.received(audio(fetch, link, it), part.length(), link.audioStart) }
        while (size == null || part.length() < size) {
            val from = part.length()
            if (fetch.purpose == OnlineFetches.Purpose.PREVIEW && from >= START_BYTES) return START_READY
            if (from >= START_BYTES) fetch.rest(REST_MS)
            fetch.awaitBandwidth()
            blocked(fetch)?.let { return it }
            val to = if (from < FIRST_BYTES) FIRST_BYTES else if (from < START_BYTES) START_BYTES else from + PIECE_BYTES
            val piece = web.read(link.url, from, minOf(to, size ?: Long.MAX_VALUE) - 1)
            currentCoroutineContext().ensureActive()
            when (piece.status) {
                206 -> Unit
                // An address also ends this way when it gets old: asked for once more, not over and over.
                403, 404, 410 -> {
                    links.remove(id)
                    if (asked++ > 1) return bySpare(fetch, link.videoId, size, sizeFile)
                    link = try { find(fetch) } catch (_: Unreadable) { return bySpare(fetch, link.videoId, size, sizeFile) }
                    continue
                }
                429 -> throw Refused(LIMITED)
                else -> throw IOException("YouTube answered ${piece.status}")
            }
            if (piece.total != size) {
                if (size != null) {
                    if (fetch.published) reject("the recording changed during playback")
                    startAgain(fetch, sizeFile)
                    size = null
                    continue
                }
                if (piece.total !in MIN_BYTES..MAX_BYTES) reject("not a song's size")
                if (!cache.reserve(part, piece.total, inUse())) return PrepareOutcome.Held("online cache is full")
                sizeFile.writeText(piece.total.toString())
                size = piece.total
            }
            FileOutputStream(part, true).use { it.write(piece.bytes) }
            fetch.received(audio(fetch, link, size), part.length(), link.audioStart)
        }
        return store(fetch, audio(fetch, link, size), sizeFile)
    }

    /** The recommended video's audio, or the same recording's on ordinary YouTube. */
    private suspend fun find(fetch: OnlineFetches.Fetch): YouTubeWeb.Link {
        val track = fetch.request.track
        val link = ask { web.link(track.videoId) } ?: run {
            val other = ask { OnlineSourceMatch.pickVideo(track, web.search(track)) }
            other?.let { ask { web.link(it.id) } }
        } ?: throw Refused(PrepareOutcome.NotAvailable("not available on YouTube"))
        if (!OnlineSourceMatch.lengthAgrees(link.durationMs, track.durationMs)) reject("length differs from the recording")
        // Previews ask for a few songs at a time: more than these are never waiting to be played.
        if (links.size > MAX_LINKS) links.clear()
        links[track.videoId] = Known(link, now())
        return link
    }

    /** Null when YouTube doesn't have it. */
    private suspend fun <T : Any> ask(question: () -> T?): T? = try {
        question().also { currentCoroutineContext().ensureActive() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: SignInConfirmNotBotException) {
        throw Refused(LIMITED)
    } catch (_: ReCaptchaException) {
        throw Refused(LIMITED)
    } catch (_: ContentNotAvailableException) {
        null
    } catch (e: IOException) {
        throw e
    } catch (e: Exception) {
        // YouTube changed something the extractor doesn't know yet; yt-dlp updates itself.
        com.harmony.core.common.crash.DiagnosticsLog.error("ONLINE_MIX", "YouTube page not understood", e)
        throw Unreadable()
    }

    private suspend fun bySpare(fetch: OnlineFetches.Fetch, videoId: String, size: Long?, sizeFile: File): PrepareOutcome {
        val part = fetch.part
        val whole = spare(videoId)
        try {
            if (whole.length() !in MIN_BYTES..MAX_BYTES) reject("not a song's size")
            if (!cache.reserve(part, whole.length(), inUse())) return PrepareOutcome.Held("online cache is full")
            if (size != whole.length() || !startsLike(whole, part)) {
                if (fetch.published) reject("the recording changed during playback")
                startAgain(fetch, sizeFile)
            }
            sizeFile.writeText(whole.length().toString())
            whole.inputStream().use { input ->
                val had = part.length()
                input.channel.position(had)
                FileOutputStream(part, true).use { input.copyTo(it) }
            }
            currentCoroutineContext().ensureActive()
            return store(fetch, PreparedAudio(fetch.request.target.path, "AAC", null, null, fetch.request.track.durationMs ?: 0, whole.length(), "YouTube"), sizeFile)
        } finally {
            whole.parentFile?.deleteRecursively()
        }
    }

    private fun startsLike(whole: File, part: File): Boolean = part.inputStream().buffered().use { a ->
        whole.inputStream().buffered().use { b ->
            generateSequence { a.read() }.takeWhile { it >= 0 }.all { it == b.read() }
        }
    }

    private fun store(fetch: OnlineFetches.Fetch, audio: PreparedAudio, sizeFile: File): PrepareOutcome {
        if (!cache.store(fetch.part, fetch.request.target, inUse())) return PrepareOutcome.Held("online cache is full")
        fetch.stream.whole = fetch.request.target
        sizeFile.delete()
        return PrepareOutcome.Ready(audio)
    }

    private fun startAgain(fetch: OnlineFetches.Fetch, sizeFile: File) {
        if (fetch.part.exists() && !fetch.part.delete()) throw IOException("could not reset partial file")
        sizeFile.delete()
    }

    private fun audio(fetch: OnlineFetches.Fetch, link: YouTubeWeb.Link, size: Long) =
        PreparedAudio(fetch.request.target.path, "AAC", null, null, link.durationMs, size, "YouTube")

    private class Refused(val outcome: PrepareOutcome) : IOException()
    private class Unreadable : Exception()
    private fun reject(reason: String): Nothing = throw Refused(PrepareOutcome.RejectedAudio(reason))

    companion object {
        /** What YouTube's AAC takes, a little over: the reserve is never counted longer than it is. */
        const val KBPS = 132

        /** A preview has its first seconds; the rest comes when it is played. */
        val START_READY = PrepareOutcome.Held("the first seconds are ready", retryAfterMs = 0)

        /** About four seconds, then sixteen in all: enough to start and to be ahead. */
        private const val FIRST_BYTES = 64L * 1024
        private const val START_BYTES = 256L * 1024
        /** Sixteen seconds of music every four. */
        private const val PIECE_BYTES = 256L * 1024
        private const val REST_MS = 4_000L
        private const val LINK_MS = 3L * 60 * 60 * 1000
        private const val MAX_LINKS = 50
        private const val MIN_BYTES = 16L * 1024
        private const val MAX_BYTES = 256L * 1024 * 1024
        private val LIMITED = YouTubeAudio.mixOutcome("http error 429")
    }
}
