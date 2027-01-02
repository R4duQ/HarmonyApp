package com.harmony.feature.downloads

import android.net.Uri
import com.harmony.core.media.model.MediaCandidate
import com.harmony.core.model.PlayerState
import com.harmony.domain.library.discovery.TrackIdentity
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.playback.OnlineSongs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.util.concurrent.TimeUnit

/** Android stages the granted media, runs the same packaged script and hands off a complete MP3. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EmbeddedPythonMixTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun preparesLocalVideoAndPassesThroughMatchingMp3WithoutAConnection() = runBlocking {
        val python = System.getenv("HARMONY_MIX_PYTHON").orEmpty()
        val ffmpeg = System.getenv("HARMONY_TEST_FFMPEG").orEmpty()
        assumeTrue("Set HARMONY_MIX_PYTHON and HARMONY_TEST_FFMPEG", python.isNotBlank() && ffmpeg.isNotBlank())
        val script = generateSequence(File(checkNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .map { File(it, "feature/downloads/src/main/assets/online_mix/phone_mix.py") }.first(File::isFile)
        val context = RuntimeEnvironment.getApplication()
        ShadowStatFs.registerStats(context.cacheDir, 2_000_000, 1_000_000, 1_000_000)
        val cache = OnlineCache(File(context.cacheDir, OnlineSongs.CACHE_DIR))
        val inspect = PythonMixClient(cache, { emptySet() }, { null })
        var launches = 0
        val embedded = EmbeddedPythonMix(context, cache, { emptySet() }, { null }, inspect::checked) { work, src, out, kbps, duration, bg ->
            launches++
            ProcessBuilder(python, "-B", script.path, ffmpeg, src.path, out.path, kbps.toString(), duration.toString(), if (bg) "1" else "0")
                .redirectErrorStream(true).redirectOutput(File(work, "test-encoder.log")).start()
        }
        val fetches = OnlineFetches(this, MutableStateFlow(PlayerState()), embedded::prepare)

        fun fixture(name: String, encoder: List<String>): File {
            val file = File(folder.root, name)
            val process = ProcessBuilder(
                ffmpeg, "-nostdin", "-v", "error", "-f", "lavfi", "-i", "anullsrc=r=44100:cl=stereo",
                "-t", "5",
                *encoder.toTypedArray(), file.path,
            ).redirectErrorStream(true).start()
            assertTrue(process.waitFor(15, TimeUnit.SECONDS))
            assertEquals(process.inputStream.bufferedReader().readText(), 0, process.exitValue())
            return file
        }

        suspend fun play(source: File, id: String, bitrate: Int): File {
            val track = CatalogTrack(id, "Test", listOf("Test Artist"), null, null, 5_000, CatalogKind.SONG, null, true)
            val uri = Uri.parse("content://com.android.externalstorage.documents/document/$id")
            shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { source.inputStream() }
            val candidate = MediaCandidate(uri.toString(), source.name, source.length(), source.lastModified(), "test")
            val local = PhoneMixRecording(candidate, TrackIdentity.of(track.title, track.artist, 5_000L))
            val dest = OnlineSongs.mp3File(context.cacheDir, id, local.cacheId, bitrate)
            val result = fetches.get(OnlineFetches.Request(track, null, bitrate, dest, local), OnlineFetches.Purpose.PLAY, false) {}
            assertTrue(result.toString(), result is PrepareOutcome.Ready)
            assertEquals(dest.path, (result as PrepareOutcome.Ready).audio.path)
            assertEquals(bitrate, OnlineSongs.mp3Bitrate(dest.invariantSeparatorsPath))
            assertFalse(File(dest.path + ".part").exists())
            assertTrue(context.cacheDir.listFiles().orEmpty().none { it.name.startsWith("online-mix-job-") })
            return dest
        }

        val input = fixture("same.mp3", listOf("-c:a", "libmp3lame", "-b:a", "320k"))
        assertArrayEquals(input.readBytes(), play(input, "aaaaaaaaaaa", 320).readBytes())
        val video = fixture("local.mp4", listOf("-c:a", "aac"))
        assertTrue(play(video, "bbbbbbbbbbb", 256).length() > 100_000)
        assertEquals(2, launches)
    }
}
