package com.harmony.feature.downloads

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.harmony.domain.online.OnlineMixCoordinator
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.PreparedAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Private jobs replace the companion server's HTTP round trip for recordings on this phone. */
internal class EmbeddedPythonMix(
    private val context: Context,
    private val cache: OnlineCache,
    private val inUse: () -> Set<String>,
    private val blocked: suspend (OnlineFetches.Fetch) -> PrepareOutcome?,
    private val inspect: (File, Long?, Int, Long) -> PreparedAudio?,
    private val runPython: (File, File, File, Int, Long, Boolean) -> Process = BundledMixPython(context)::start,
) {
    suspend fun prepare(fetch: OnlineFetches.Fetch): PrepareOutcome {
        val request = fetch.request
        val recording = checkNotNull(request.phone)
        val duration = recording.identity.durationMs
        val limit = PhoneMixLibrary.MAX_SOURCE_BYTES
        val expectedBytes = (duration * request.bitrate / 8 + 512 * 1024).coerceAtMost(64L * 1024 * 1024)
        val sourceBudget = recording.file.sizeBytes.takeIf { it > 0 } ?: limit
        val free = StatFs(context.cacheDir.path).availableBytes
        if (free < sourceBudget + expectedBytes + 128L * 1024 * 1024) return PrepareOutcome.Held("not enough free space")
        blocked(fetch)?.let { return it }
        if (!cache.reserve(fetch.part, expectedBytes, inUse())) return PrepareOutcome.Held("online cache is full")
        var work: File? = null
        return try {
            val staging = Files.createTempDirectory(context.cacheDir.toPath(), "online-mix-job-").toFile()
            work = staging
            val source = File(staging, "source")
            val output = File(staging, "result.mp3")
            val uri = Uri.parse(recording.file.uri)
            val readable = context.contentResolver.openInputStream(uri)
                ?: return PrepareOutcome.NotAvailable(OnlineMixCoordinator.MISSING_RECORDING_DETAIL)
            readable.use { input ->
                source.outputStream().use { out ->
                    var total = 0L
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        fetch.awaitBandwidth()
                        val size = input.read(buffer)
                        if (size < 0) break
                        total += size
                        if (total > sourceBudget) return PrepareOutcome.RejectedAudio("recording size changed or exceeds the limit")
                        out.write(buffer, 0, size)
                    }
                }
            }
            fetch.awaitBandwidth()
            blocked(fetch)?.let { return it }
            val process = runPython(staging, source, output, request.bitrate, duration, fetch.purpose != OnlineFetches.Purpose.PLAY)
            if (!awaitDownloadProcess(process, 120_000L) || process.exitValue() != 0) {
                return PrepareOutcome.RejectedAudio("could not prepare an MP3 from this file")
            }
            blocked(fetch)?.let { return it }
            currentCoroutineContext().ensureActive()
            val audio = inspect(output, duration, request.bitrate, 2_000L)
                ?: return PrepareOutcome.RejectedAudio("the prepared MP3 does not match the recording")
            val stored = audio.sizeBytes <= expectedBytes && synchronized(cache) {
                cache.release(fetch.part)
                cache.store(output, request.target, inUse())
            }
            if (!stored) {
                return PrepareOutcome.Held("online cache is full")
            }
            PrepareOutcome.Ready(audio.copy(path = request.target.path))
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            PrepareOutcome.Held(OnlineMixCoordinator.CHOOSE_FOLDER_DETAIL)
        } catch (_: IOException) {
            PrepareOutcome.TemporaryError("could not read or prepare the phone recording")
        } catch (_: IllegalStateException) {
            PrepareOutcome.Held("the built-in Python runtime is unavailable")
        } finally {
            cache.release(fetch.part)
            work?.deleteRecursively()
        }
    }
}
