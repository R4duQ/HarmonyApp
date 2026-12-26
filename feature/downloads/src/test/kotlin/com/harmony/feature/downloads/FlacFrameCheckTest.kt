package com.harmony.feature.downloads

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Random

class FlacFrameCheckTest {
    @get:Rule val folder = TemporaryFolder()
    private val whole = TestFlac.encode(TestFlac.pcm(44_100, 5), listOf("TITLE=Harbour"))

    private fun damage(bytes: ByteArray): String? =
        FlacFrameCheck.damage(folder.newFile().apply { writeBytes(bytes) })

    @Test fun aWholeSongPasses() = assertNull(damage(whole))

    @Test fun tagsAfterTheMusicAreNotDamage() = assertNull(damage(whole + "TAG".toByteArray() + ByteArray(125)))

    @Test fun oneWrongByteAnywhereInTheAudioIsFound() {
        for (at in listOf(whole.size / 3, whole.size / 2, whole.size - 1)) {
            assertNotNull("byte $at", damage(whole.copyOf().also { it[at] = (it[at] + 1).toByte() }))
        }
    }

    @Test fun noiseBehindAGoodStartIsFound() = assertNotNull(damage(damaged(whole)))

    @Test fun aSongCutInTheMiddleOfAFrameIsFound() = assertNotNull(damage(whole.copyOf(whole.size - 1000)))

    @Test fun aFileThatEndsInItsHeaderIsFound() = assertNotNull(damage(whole.copyOf(60)))

    /** FFmpeg's compressed frames, at 16 and 24 bits; only where FFmpeg is installed. */
    @Test fun realEncodersFramesPass() {
        for (format in listOf("s16" to 44_100, "s32" to 96_000)) {
            val file = File(folder.root, "ffmpeg-${format.second}.flac")
            val made = runCatching {
                ProcessBuilder(
                    "ffmpeg", "-v", "error", "-nostdin", "-f", "lavfi", "-i", "anoisesrc=d=5:c=pink:r=${format.second}",
                    "-ac", "2", "-sample_fmt", format.first, "-c:a", "flac", file.path,
                ).inheritIO().start().waitFor() == 0
            }.getOrDefault(false)
            assumeTrue("FFmpeg is not installed", made)
            assertNull(FlacFrameCheck.damage(file))
        }
    }

    companion object {
        /** [flac] with its metadata and the start of its first frame as they were, and noise from there on. */
        fun damaged(flac: ByteArray): ByteArray = flac.copyOf().also { bytes ->
            val random = Random(3)
            for (i in 1_000 until bytes.size) bytes[i] = random.nextInt(256).toByte()
        }
    }
}
