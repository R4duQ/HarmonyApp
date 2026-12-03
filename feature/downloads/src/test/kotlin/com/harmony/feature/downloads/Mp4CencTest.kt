package com.harmony.feature.downloads

import com.harmony.domain.library.dolby.DolbyCodec
import com.harmony.domain.library.dolby.DolbyMp4Probe
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File

/**
 * The AC-4 files are 19 real AC-4 frames (AndroidX Media's sample_ac4.mp4)
 * packed and encrypted by resources/cenc/make_fixtures.py; FFmpeg's own
 * decryption gives back exactly the same frames from each of them. The FLAC
 * file was encrypted by FFmpeg itself, so Harmony's decryption is held to an
 * implementation it shares nothing with.
 */
class Mp4CencTest {
    @get:Rule val temp = TemporaryFolder()

    private val key = hex("00112233445566778899aabbccddeeff")
    private val wrongKey = hex("00112233445566778899aabbccddeefe")
    private val ac4Files = listOf("ac4-cenc.mp4", "ac4-cbcs.mp4", "ac4-cenc-fragmented.mp4", "ac4-cbcs-fragmented.mp4")

    private fun fixture(name: String) = File(javaClass.getResource("/cenc/$name")!!.toURI())
    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val ac4Frames: List<ByteArray> by lazy {
        val input = DataInputStream(fixture("ac4-frames.bin").inputStream())
        buildList { while (input.available() > 0) add(ByteArray(input.readInt()).also(input::readFully)) }
    }

    private fun samplesOf(bytes: ByteArray, result: Mp4Cenc.Result) =
        result.samples.map { bytes.copyOfRange(it.offset, it.offset + it.size) }

    @Test fun everySchemeAndLayoutGivesBackTheFrames() {
        for (name in ac4Files) {
            val bytes = fixture(name).readBytes()
            val result = Mp4Cenc.decrypt(bytes, key)
            assertEquals(name, "ac-4", result.format)
            assertTrue(name, result.wasEncrypted)
            val frames = samplesOf(bytes, result)
            assertEquals(name, ac4Frames.size, frames.size)
            frames.zip(ac4Frames).forEach { (got, want) -> assertArrayEquals(name, want, got) }
            assertTrue(name, result.samples.all { it.headEncrypted })
            assertEquals(name, Ac4FrameCheck.Verdict.OK, Ac4FrameCheck.check(bytes, result.samples, result.config, true))
        }
    }

    @Test fun theResultIsAPlainAc4FilePlayersRead() {
        for (name in ac4Files) {
            val bytes = fixture(name).readBytes()
            Mp4Cenc.decrypt(bytes, key)
            val info = DolbyMp4Probe.probe(bytes)!!
            assertEquals(name, "ac-4", info.format)
            assertEquals(name, DolbyCodec.AC4, info.codec)
            assertFalse(name, info.encrypted)
            // Same size: no offset in the file had to move.
            assertEquals(name, fixture(name).length(), bytes.size.toLong())
            // Decrypting it again finds nothing encrypted and the same frames.
            val again = Mp4Cenc.decrypt(bytes, key)
            assertFalse(name, again.wasEncrypted)
            assertEquals(name, Ac4FrameCheck.Verdict.OK, Ac4FrameCheck.check(bytes, again.samples, again.config, false))
            samplesOf(bytes, again).zip(ac4Frames).forEach { (got, want) -> assertArrayEquals(name, want, got) }
        }
    }

    /** CI sets HARMONY_TEST_FFMPEG: FFmpeg, reading Harmony's result as a plain file, finds the same frames. */
    @Test fun ffmpegReadsTheResultAsTheOriginalFrames() {
        val ffmpeg = System.getenv("HARMONY_TEST_FFMPEG").orEmpty()
        org.junit.Assume.assumeTrue("Set HARMONY_TEST_FFMPEG to read the results with FFmpeg", ffmpeg.isNotBlank())
        val expected = ByteArrayOutputStream().apply { ac4Frames.forEach(::write) }.toByteArray()
        for (name in ac4Files) {
            val bytes = fixture(name).readBytes()
            Mp4Cenc.decrypt(bytes, key)
            val file = File(temp.root, "clear-$name").apply { writeBytes(bytes) }
            val process = ProcessBuilder(ffmpeg, "-v", "error", "-i", file.path, "-map", "0:a", "-c", "copy", "-f", "data", "-")
                .redirectError(File(temp.root, "ffmpeg.log")).start()
            val out = process.inputStream.readBytes()
            assertEquals(name, 0, process.waitFor())
            assertArrayEquals(name, expected, out)
        }
    }

    @Test fun aWrongKeyIsCaught() {
        for (name in ac4Files) {
            val bytes = fixture(name).readBytes()
            val result = Mp4Cenc.decrypt(bytes, wrongKey)
            assertEquals(name, Ac4FrameCheck.Verdict.WRONG, Ac4FrameCheck.check(bytes, result.samples, result.config, true))
        }
    }

    @Test fun framesWhoseHeadersWereNeverEncryptedCannotProveTheKey() {
        // The right key and a wrong one both leave readable frame headers here.
        for (k in listOf(key, wrongKey)) {
            val bytes = fixture("ac4-cenc-clear-head.mp4").readBytes()
            val result = Mp4Cenc.decrypt(bytes, k)
            assertTrue(result.samples.none { it.headEncrypted })
            assertEquals(Ac4FrameCheck.Verdict.UNVERIFIABLE, Ac4FrameCheck.check(bytes, result.samples, result.config, true))
        }
        // With the right key, its frames are still the original ones.
        val bytes = fixture("ac4-cenc-clear-head.mp4").readBytes()
        samplesOf(bytes, Mp4Cenc.decrypt(bytes, key)).zip(ac4Frames).forEach { (got, want) -> assertArrayEquals(want, got) }
    }

    @Test fun ffmpegsOwnEncryptionDecryptsToTheSameAudio() {
        val bytes = fixture("flac-ffmpeg-cenc.mp4").readBytes()
        val result = Mp4Cenc.decrypt(bytes, key)
        assertEquals("fLaC", result.format)
        val joined = ByteArrayOutputStream().apply { samplesOf(bytes, result).forEach(::write) }.toByteArray()
        assertArrayEquals(fixture("flac-frames.bin").readBytes(), joined)
    }

    @Test fun brokenFilesAreRefusedNotGuessedAt() {
        val good = fixture("ac4-cenc.mp4").readBytes()
        for (bytes in listOf(ByteArray(0), "not an mp4 at all".toByteArray(), good.copyOf(200), good.copyOf(good.size - 100))) {
            try {
                Mp4Cenc.decrypt(bytes, key)
                fail("expected a failure for ${bytes.size} bytes")
            } catch (_: Mp4Cenc.Failure) {
            }
        }
    }

    @Test fun amazonsAc4IsFinishedWithoutFfmpeg() = runBlocking {
        val response = JSONObject().put(
            "decryption", JSONObject().put("strategy", "ffmpeg.mov_key").put("key", "00112233445566778899aabbccddeeff").put("input_format", "mov"),
        )
        for (name in ac4Files) {
            val source = File(temp.root, "amazon.flac").apply { writeBytes(fixture(name).readBytes()) }
            val done = AmazonDownloadFinalizer.finish("amazon", response, source, temp.root, AmazonDownloadFinalizer.AC4_CODECS) {
                error("FFmpeg cannot handle AC-4")
            }
            assertEquals("ac4", done.codec)
            assertEquals(DolbyCodec.AC4, DolbyMp4Probe.probe(done.file)!!.codec)
            assertFalse(DolbyMp4Probe.probe(done.file)!!.encrypted)
            done.file.delete()
        }
        // A wrong key, frames that cannot prove the key, and a file that is not AC-4 are not kept.
        val wrong = JSONObject(response.toString()).apply { getJSONObject("decryption").put("key", "00112233445566778899aabbccddeefe") }
        val cases = listOf(
            Triple(wrong, "ac4-cenc.mp4", "decode"),
            Triple(response, "ac4-cenc-clear-head.mp4", "ac4_unverifiable"),
            Triple(response, "flac-ffmpeg-cenc.mp4", "codec"),
        )
        for ((r, name, stage) in cases) {
            val source = File(temp.root, "amazon.flac").apply { writeBytes(fixture(name).readBytes()) }
            try {
                AmazonDownloadFinalizer.finish("amazon", r, source, temp.root, AmazonDownloadFinalizer.AC4_CODECS) { error("no FFmpeg") }
                fail("expected $stage for $name")
            } catch (f: AmazonDownloadFinalizer.Failure) {
                assertEquals(name, stage, f.stage)
            }
            assertEquals(0, temp.root.listFiles()!!.count { it.name.startsWith("harmony-amazon-") })
        }
    }
}
