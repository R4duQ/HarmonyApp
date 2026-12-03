package com.harmony.feature.downloads

import com.harmony.domain.library.dolby.DolbyCodec
import com.harmony.domain.library.dolby.DolbyMp4Probe
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

class Mp4MetadataWriterTest {
    @get:Rule val temp = TemporaryFolder()

    private val tags = FlacMetadataWriter.Tags(
        title = "Blinding Lights", artist = "The Weeknd", album = "After Hours",
        albumArtist = "The Weeknd", isrc = "USUG11904206", trackNumber = 9, totalTracks = 14, date = "2020",
    )
    private val payload = ByteArray(64) { (it * 7 + 3).toByte() }

    private fun box(type: String, body: ByteArray) =
        ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(body).array()

    private fun full(type: String, body: ByteArray) = box(type, ByteArray(4) + body)
    private fun int(v: Int) = ByteBuffer.allocate(4).putInt(v).array()
    private fun long(v: Long) = ByteBuffer.allocate(8).putLong(v).array()

    /** An E-AC-3 sample entry with a dec3 box that carries the Atmos (JOC) flag. */
    private fun stsd(): ByteArray {
        val dec3 = box("dec3", byteArrayOf(0x08, 0x00, 0x20, 0x0F, 0x00, 0x01, 0x10))
        val fixed = ByteArray(28)
        fixed[7] = 1
        fixed[17] = 6
        fixed[19] = 16
        int(48_000 shl 16).copyInto(fixed, 24)
        return full("stsd", int(1) + box("ec-3", fixed + dec3))
    }

    private fun moov(offset: Long, udta: ByteArray? = null): ByteArray {
        val stbl = box("stbl", stsd() + full("stco", int(1) + int(offset.toInt())))
        val trak = box("trak", box("mdia", box("hdlr", ByteArray(8) + "soun".toByteArray() + ByteArray(12)) + box("minf", stbl)))
        return box("moov", full("mvhd", ByteArray(96)) + trak + (udta ?: ByteArray(0)))
    }

    private fun ftyp() = box("ftyp", "M4A ".toByteArray() + int(0) + "isomdby1".toByteArray())

    /** moov before the audio: its chunk offset must follow the audio after tagging. */
    private fun moovFirst(udta: ByteArray? = null): File {
        val head = ftyp()
        val provisional = moov(0, udta)
        val offset = (head.size + provisional.size + 8).toLong()
        return temp.newFile().apply { writeBytes(head + moov(offset, udta) + box("mdat", payload)) }
    }

    private fun chunkOffset(file: File): Long {
        val bytes = file.readBytes()
        val at = indexOf(bytes, "stco".toByteArray()) + 4 + 4 + 4
        return ByteBuffer.wrap(bytes, at, 4).int.toLong()
    }

    private fun indexOf(bytes: ByteArray, needle: ByteArray): Int =
        (0..bytes.size - needle.size).first { i -> needle.indices.all { bytes[i + it] == needle[it] } }

    @Test fun writesTheSongsTagsAndKeepsTheAudioWhereItsOffsetsSay() {
        val source = moovFirst()
        val output = File(temp.root, "out.m4a")
        assertTrue(Mp4MetadataWriter.rewrite(source, output, tags, null))

        val read = Mp4MetadataWriter.readTextTags(output)
        assertEquals("Blinding Lights", read["©nam"])
        assertEquals("The Weeknd", read["©ART"])
        assertEquals("After Hours", read["©alb"])
        assertEquals("2020", read["©day"])

        val offset = chunkOffset(output)
        val bytes = output.readBytes()
        assertArrayEquals(payload, bytes.copyOfRange(offset.toInt(), offset.toInt() + payload.size))
        // Still the same Dolby Atmos audio.
        assertEquals(DolbyCodec.EAC3_JOC, DolbyMp4Probe.probe(output)?.codec)
    }

    @Test fun audioBeforeMoovNeedsNoOffsetChange() {
        val head = ftyp()
        val mdat = box("mdat", payload)
        val offset = (head.size + 8).toLong()
        val source = temp.newFile().apply { writeBytes(head + mdat + moov(offset)) }
        val output = File(temp.root, "out.m4a")
        assertTrue(Mp4MetadataWriter.rewrite(source, output, tags, null))
        assertEquals(offset, chunkOffset(output))
        assertEquals("Blinding Lights", Mp4MetadataWriter.readTextTags(output)["©nam"])
    }

    @Test fun keepsItemsItDoesNotWriteAndReplacesTheOnesItDoes() {
        fun item(type: String, text: String) = box(type, box("data", int(1) + int(0) + text.toByteArray()))
        val hdlr = full("hdlr", int(0) + "mdir".toByteArray() + "appl".toByteArray() + ByteArray(9))
        val udta = box("udta", full("meta", hdlr + box("ilst", item("©nam", "Old title") + item("©gen", "Pop"))))
        val output = File(temp.root, "out.m4a")
        assertTrue(Mp4MetadataWriter.rewrite(moovFirst(udta), output, tags, null))
        val read = Mp4MetadataWriter.readTextTags(output)
        assertEquals("Blinding Lights", read["©nam"])
        assertEquals("Pop", read["©gen"])
    }

    @Test fun embedsTheCover() {
        val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3)
        val output = File(temp.root, "out.m4a")
        val art = FlacMetadataWriter.Artwork(cover, "image/jpeg", 1, 1, 24)
        assertTrue(Mp4MetadataWriter.rewrite(moovFirst(), output, tags, art))
        val bytes = output.readBytes()
        val at = indexOf(bytes, "covr".toByteArray())
        // covr > data: type 13 (JPEG), then the image.
        assertEquals(13, ByteBuffer.wrap(bytes, at + 12, 4).int)
        assertArrayEquals(cover, bytes.copyOfRange(at + 20, at + 20 + cover.size))
    }

    @Test fun movesAFragmentsExplicitBaseOffsetAndDropsTheIndex() {
        val head = ftyp()
        val moov = box("moov", full("mvhd", ByteArray(96)) + box("trak", box("mdia", box("minf", box("stbl", stsd())))))
        fun moof(base: Long) = box("moof", box("traf", box("tfhd", int(0x1) + int(1) + long(base))))
        val provisional = moof(0)
        val base = (head.size + moov.size + provisional.size + 8).toLong()
        val mfra = box("mfra", box("mfro", ByteArray(8)))
        val source = temp.newFile().apply { writeBytes(head + moov + moof(base) + box("mdat", payload) + mfra) }
        val output = File(temp.root, "out.m4a")
        assertTrue(Mp4MetadataWriter.rewrite(source, output, tags, null))

        val bytes = output.readBytes()
        val at = indexOf(bytes, "tfhd".toByteArray()) + 4 + 4 + 4
        val moved = ByteBuffer.wrap(bytes, at, 8).long
        assertArrayEquals(payload, bytes.copyOfRange(moved.toInt(), moved.toInt() + payload.size))
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("mfra"))
    }

    /** Real files FFmpeg wrote (moov first, and moov after the audio): the decoded audio must not change. */
    @Test fun realFilesKeepTheirAudioExactly() {
        for (name in listOf("eac3-5.1.m4a", "eac3-stereo-moov-last.m4a")) {
            val source = File(javaClass.getResource("/dolby/$name")!!.toURI())
            val output = File(temp.root, "tagged-$name")
            assertTrue(name, Mp4MetadataWriter.rewrite(source, output, tags, null))
            assertEquals(name, "Blinding Lights", Mp4MetadataWriter.readTextTags(output)["\u00A9nam"])
            assertEquals(name, DolbyMp4Probe.probe(source), DolbyMp4Probe.probe(output))
            val ffmpeg = System.getenv("HARMONY_TEST_FFMPEG").orEmpty()
            if (ffmpeg.isNotBlank()) {
                fun pcm(file: File): String {
                    val process = ProcessBuilder(ffmpeg, "-v", "error", "-i", file.path, "-f", "md5", "-").redirectErrorStream(true).start()
                    return process.inputStream.bufferedReader().readText().trim().also { process.waitFor() }
                }
                assertEquals(name, pcm(source), pcm(output))
            }
        }
    }

    @Test fun leavesALayoutItCannotMoveAlone() {
        val head = ftyp()
        val sidx = full("sidx", ByteArray(24))
        val source = temp.newFile().apply { writeBytes(head + sidx + moov(0) + box("mdat", payload)) }
        val output = File(temp.root, "out.m4a")
        assertFalse(Mp4MetadataWriter.rewrite(source, output, tags, null))
        assertFalse(output.exists())
    }

    @Test fun notAnMp4IsLeftAlone() {
        val source = temp.newFile().apply { writeBytes("fLaC".toByteArray() + ByteArray(40)) }
        val output = File(temp.root, "out.m4a")
        assertFalse(Mp4MetadataWriter.rewrite(source, output, tags, null))
        assertNull(Mp4MetadataWriter.readTextTags(source)["©nam"])
        RandomAccessFile(source, "r").use { assertEquals(44L, it.length()) }
    }
}
