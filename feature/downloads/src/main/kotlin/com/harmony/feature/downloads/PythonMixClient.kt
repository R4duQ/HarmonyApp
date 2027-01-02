package com.harmony.feature.downloads

import com.harmony.core.common.online.OnlineMixServer
import com.harmony.domain.library.discovery.TrackIdentity
import com.harmony.domain.online.OnlineMixCoordinator
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.PreparedAudio
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpRetryException
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.math.abs

/** Search the paired library by recording. The server never receives a YouTube URL or catalog id. */
internal class PythonMixClient(
    private val cache: OnlineCache,
    private val inUse: () -> Set<String>,
    private val blocked: suspend (OnlineFetches.Fetch) -> PrepareOutcome?,
) {
    private data class Match(val id: String, val digest: String, val audio: PreparedAudio)

    fun cached(request: OnlineFetches.Request): PreparedAudio? =
        checked(request.target, request.track.durationMs, request.bitrate)?.also {
            request.target.setLastModified(System.currentTimeMillis())
        }

    fun checked(file: File, expectedMs: Long?, bitrate: Int, toleranceMs: Long = 4_000L): PreparedAudio? {
        if (!file.isFile) return null
        return try {
            val start = audioStart(file, bitrate) ?: return null
            val duration = (file.length() - start) * 8 / bitrate
            if (duration <= 0 || expectedMs?.let { it > 0 && abs(duration - it) > toleranceMs } == true) return null
            PreparedAudio(file.path, "MP3", null, null, duration, file.length(), "Python")
        } catch (_: IOException) {
            null
        }
    }

    suspend fun download(fetch: OnlineFetches.Fetch): PrepareOutcome {
        val request = fetch.request
        cached(request)?.let { return PrepareOutcome.Ready(it) }
        blocked(fetch)?.let { return it }
        val directory = request.target.parentFile ?: return PrepareOutcome.Held("missing cache directory")
        if (!directory.mkdirs() && !directory.isDirectory) return PrepareOutcome.Held("could not open the online cache")
        val tag = File(fetch.part.path + ".etag")
        return try {
            if (request.target.exists() && !request.target.delete()) return PrepareOutcome.Held("could not replace invalid MP3")
            val match = resolve(request)
            currentCoroutineContext().ensureActive()
            if (!cache.reserve(fetch.part, match.audio.sizeBytes, inUse())) return PrepareOutcome.Held("online cache is full")
            transfer(fetch, match, tag)
            currentCoroutineContext().ensureActive()
            if (!cache.store(fetch.part, request.target, inUse())) return PrepareOutcome.Held("online cache is full")
            fetch.stream.whole = request.target
            tag.delete()
            PrepareOutcome.Ready(match.audio)
        } catch (e: SourceFailure) {
            if (e.outcome is PrepareOutcome.RejectedAudio) {
                fetch.part.delete()
                tag.delete()
            }
            e.outcome
        } catch (_: JSONException) {
            PrepareOutcome.RejectedAudio("invalid recording details")
        } catch (_: SSLHandshakeException) {
            PrepareOutcome.Held(OnlineMixCoordinator.PAIR_SERVER_DETAIL)
        } catch (_: SSLPeerUnverifiedException) {
            PrepareOutcome.Held(OnlineMixCoordinator.PAIR_SERVER_DETAIL)
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            PrepareOutcome.TemporaryError(OnlineMixCoordinator.SERVER_OFFLINE_DETAIL, retryAfterMs = 5_000, blocksQueue = true)
        } finally {
            cache.release(fetch.part)
            if (!fetch.part.isFile) tag.delete()
        }
    }

    private fun resolve(request: OnlineFetches.Request): Match {
        val track = request.track
        val artist = track.artists.firstOrNull().orEmpty()
        if (artist.isBlank() || track.title.isBlank()) throw SourceFailure(PrepareOutcome.NotAvailable("missing recording details"))
        val query = JSONObject()
            .put("artist", artist).put("title", track.title)
            .put("durationMs", track.durationMs ?: 0L).put("bitrateKbps", request.bitrate)
            .toString().toByteArray(Charsets.UTF_8)
        val connection = checkNotNull(request.server).open("/v1/resolve")
        val json = try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.readTimeout = 30_000 // First conversion of a recording on a slower computer.
            connection.setRequestProperty("Content-Type", "application/json")
            // A small buffered JSON body lets HTTP clients surface a 401 without resending it.
            connection.outputStream.use { it.write(query) }
            checkStatus(connection, 200)
            JSONObject(OnlineMixServer.readReply(connection))
        } finally {
            connection.disconnect()
        }
        val id = json.getString("id")
        val digest = json.getString("sha256")
        val duration = json.getLong("durationMs")
        val size = json.getLong("sizeBytes")
        val have = TrackIdentity.of(json.getString("title"), json.getString("artist"), duration)
        val want = TrackIdentity.of(track.title, artist, track.durationMs ?: 0)
        if (!HEX.matches(id) || !HEX.matches(digest) || duration <= 0 || size !in 128L..MAX_BYTES ||
            json.getInt("bitrateKbps") != request.bitrate || !TrackIdentity.same(want, have)
        ) reject("recording or MP3 quality differs from the request")
        return Match(id, digest, PreparedAudio(request.target.path, "MP3", null, null, duration, size, "Python"))
    }

    private suspend fun transfer(fetch: OnlineFetches.Fetch, match: Match, tag: File) {
        val request = fetch.request
        val part = fetch.part
        val size = match.audio.sizeBytes
        val reusable = part.isFile && part.length() in 1..size &&
            tag.isFile && tag.length() == 64L && tag.readText() == match.digest
        if (!reusable) {
            if (fetch.published) reject("the recording changed during playback")
            if (part.exists() && !part.delete()) throw IOException("could not reset partial file")
            tag.writeText(match.digest)
        }
        val offset = part.length()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        if (offset > 0) part.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        if (offset < size) {
            fetch.awaitBandwidth()
            blocked(fetch)?.let { throw SourceFailure(it) }
            val connection = checkNotNull(request.server).open("/v1/audio/${match.id}/${request.bitrate}")
            try {
                val etag = "\"${match.digest}\""
                if (offset > 0) {
                    connection.setRequestProperty("Range", "bytes=$offset-")
                    connection.setRequestProperty("If-Range", etag)
                }
                checkStatus(connection, if (offset > 0) 206 else 200)
                if (connection.contentType?.substringBefore(';') != "audio/mpeg" ||
                    connection.contentLengthLong != size - offset || connection.getHeaderField("ETag") != etag ||
                    (offset > 0 && connection.getHeaderField("Content-Range") != "bytes $offset-${size - 1}/$size")
                ) reject("invalid MP3 response")
                connection.inputStream.use { input ->
                    FileOutputStream(part, offset > 0).use { output ->
                        var received = offset
                        var start: Long? = null
                        var checkedAt = System.nanoTime()
                        while (received < size) {
                            fetch.awaitBandwidth()
                            if (System.nanoTime() - checkedAt >= 1_000_000_000L) {
                                blocked(fetch)?.let { throw SourceFailure(it) }
                                checkedAt = System.nanoTime()
                            }
                            val count = input.read(buffer)
                            if (count < 0) throw IOException("MP3 transfer stopped")
                            received += count
                            if (received > size) reject("oversized MP3 response")
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            if (start == null) start = audioStart(part, request.bitrate)
                            if (start != null) {
                                checkDuration(match, start, request.bitrate)
                                fetch.received(match.audio, received, start)
                            }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        val start = audioStart(part, request.bitrate) ?: reject("missing MP3 frames")
        checkDuration(match, start, request.bitrate)
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (part.length() != size || actual != match.digest) reject("incomplete or damaged MP3 file")
    }

    private fun checkDuration(match: Match, start: Long, bitrate: Int) {
        val duration = (match.audio.sizeBytes - start) * 8 / bitrate
        if (abs(duration - match.audio.durationMs) > 2_000L) reject("MP3 length differs from the recording")
    }

    private fun checkStatus(connection: HttpsURLConnection, expected: Int) {
        val status = try { connection.responseCode } catch (e: HttpRetryException) { e.responseCode() }
        when (status) {
            expected -> return
            401, 403 -> throw SourceFailure(PrepareOutcome.Held(OnlineMixCoordinator.PAIR_SERVER_DETAIL))
            404 -> throw SourceFailure(PrepareOutcome.NotAvailable(OnlineMixCoordinator.MISSING_RECORDING_DETAIL))
            429, in 500..599 -> throw IOException("Python server busy")
            else -> reject("unexpected Python response ($status)")
        }
    }

    /** Wait past any embedded cover, then check MPEG-1 Layer III at the requested bitrate. */
    private fun audioStart(file: File, bitrate: Int): Long? {
        if (file.length() < 10) return null
        RandomAccessFile(file, "r").use { input ->
            var start = 0L
            val header = input.readInt()
            if (header ushr 8 == 0x494433) {
                input.seek(6)
                repeat(4) {
                    val byte = input.readUnsignedByte()
                    if (byte > 127) reject("invalid MP3 tag")
                    start = (start shl 7) or byte.toLong()
                }
                start += 10
            }
            if (input.length() < start + 4) return null
            input.seek(start)
            val frame = input.readInt()
            val bitrateIndex = if (bitrate == 320) 14 else 13
            if (frame ushr 17 != 0x7ffd || (frame ushr 12 and 15) != bitrateIndex || (frame ushr 10 and 3) == 3) {
                reject("invalid MP3 format or bitrate")
            }
            return start
        }
    }

    private class SourceFailure(val outcome: PrepareOutcome) : IOException()
    private fun reject(reason: String): Nothing = throw SourceFailure(PrepareOutcome.RejectedAudio(reason))

    private companion object {
        val HEX = Regex("[0-9a-f]{64}")
        const val MAX_BYTES = 64L * 1024 * 1024
    }
}
