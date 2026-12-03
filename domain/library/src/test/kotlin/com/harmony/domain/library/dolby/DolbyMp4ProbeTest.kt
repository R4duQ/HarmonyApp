package com.harmony.domain.library.dolby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The fixtures are real files FFmpeg wrote (0.2 s of a tone): E-AC-3 5.1 with
 * `moov` first, E-AC-3 stereo with `moov` after the audio, and AAC. FFmpeg's
 * muxer does not set the Atmos (JOC) flag, so Atmos is tested by setting it
 * in a copy, as Tidal's files carry it, and in a built `dec3`.
 */
class DolbyMp4ProbeTest {

    private fun fixture(name: String) = File(javaClass.getResource("/dolby/$name")!!.toURI())

    @Test fun eac3With51ChannelsIsDolbyDigitalPlus() {
        val info = DolbyMp4Probe.probe(fixture("eac3-5.1.m4a"))!!
        assertEquals("ec-3", info.format)
        assertEquals(DolbyCodec.EAC3, info.codec)
        assertFalse(info.encrypted)
        assertEquals(48_000, info.sampleRateHz)
        assertEquals(6, info.channels)
    }

    @Test fun moovAfterTheAudioIsFound() {
        val info = DolbyMp4Probe.probe(fixture("eac3-stereo-moov-last.m4a"))!!
        assertEquals(DolbyCodec.EAC3, info.codec)
        assertEquals(44_100, info.sampleRateHz)
        assertEquals(2, info.channels)
    }

    @Test fun theAtmosFlagMakesItAtmos() {
        val bytes = fixture("eac3-5.1.m4a").readBytes()
        val dec3 = indexOf(bytes, "dec3".toByteArray()) - 4
        val size = readInt(bytes, dec3)
        // The last byte of dec3: reserved (7 bits) + flag_ec3_extension_type_a.
        bytes[dec3 + size - 1] = 0x01
        val info = DolbyMp4Probe.probe(bytes)!!
        assertEquals(DolbyCodec.EAC3_JOC, info.codec)
        assertTrue(info.codec!!.isAtmos)
        assertEquals("Dolby Atmos", info.codec!!.label)
    }

    @Test fun aacIsNotDolby() {
        val info = DolbyMp4Probe.probe(fixture("aac.m4a"))!!
        assertEquals("mp4a", info.format)
        assertNull(info.codec)
    }

    @Test fun notAnMp4() {
        assertNull(DolbyMp4Probe.probe("fLaC and then some bytes".toByteArray()))
        assertNull(DolbyMp4Probe.probe(ByteArray(0)))
        // A cut-off file: ftyp, then a moov that claims more than there is.
        val cut = mp4(sampleEntry("ec-3", box("dec3", dec3(joc = true)))).copyOf(60)
        assertNull(DolbyMp4Probe.probe(cut))
    }

    @Test fun builtAtmosAndAc4AndEncrypted() {
        assertEquals(DolbyCodec.EAC3_JOC, DolbyMp4Probe.probe(mp4(sampleEntry("ec-3", box("dec3", dec3(joc = true)))))!!.codec)
        assertEquals(DolbyCodec.EAC3, DolbyMp4Probe.probe(mp4(sampleEntry("ec-3", box("dec3", dec3(joc = false)))))!!.codec)

        val ac4 = DolbyMp4Probe.probe(mp4(sampleEntry("ac-4", box("dac4", ByteArray(8)))))!!
        assertEquals(DolbyCodec.AC4, ac4.codec)
        assertFalse(ac4.encrypted)

        // Encrypted audio names its format in sinf/frma; Harmony keeps none of it.
        val sinf = box("sinf", box("frma", "ec-3".toByteArray()))
        val enca = DolbyMp4Probe.probe(mp4(sampleEntry("enca", sinf + box("dec3", dec3(joc = true)))))!!
        assertEquals("ec-3", enca.format)
        assertTrue(enca.encrypted)
    }

    @Test fun theVideoTrackIsSkipped() {
        val video = box("trak", box("mdia", hdlr("vide") + box("minf", box("stbl", stsd(sampleEntry("avc1", ByteArray(0)))))))
        val audio = box("trak", box("mdia", hdlr("soun") + box("minf", box("stbl", stsd(sampleEntry("ec-3", box("dec3", dec3(joc = true))))))))
        val file = box("ftyp", "isom".toByteArray() + ByteArray(4)) + box("moov", video + audio)
        assertEquals(DolbyCodec.EAC3_JOC, DolbyMp4Probe.probe(file)!!.codec)
    }

    // -- Atmos read from the frames themselves -------------------------------

    /** The start of the first mdat's payload: the first E-AC-3 frames. */
    private fun frames(bytes: ByteArray): ByteArray {
        val mdat = indexOf(bytes, "mdat".toByteArray())
        return bytes.copyOfRange(mdat + 4, bytes.size)
    }

    /** [frame] with its single addbsie bit at [at] (0) replaced by addbsie=1, addbsil=1 and the Atmos byte. */
    private fun withAtmosBits(frame: ByteArray, at: Int, flag: Boolean): ByteArray {
        val bits = ArrayList<Boolean>(frame.size * 8 + 24)
        for (i in 0 until frame.size * 8) bits += (frame[i / 8].toInt() shr (7 - i % 8)) and 1 == 1
        assertFalse("addbsie is 0 in FFmpeg's frame", bits[at])
        val insert = "1" + "000001" + (if (flag) "00000001" else "00000000") + "00010000"
        val out = bits.subList(0, at) + insert.map { it == '1' } + bits.subList(at + 1, bits.size)
        return ByteArray((out.size + 7) / 8).also { bytes ->
            out.forEachIndexed { i, bit -> if (bit) bytes[i / 8] = (bytes[i / 8].toInt() or (1 shl (7 - i % 8))).toByte() }
        }
    }

    @Test fun framesWithoutTheAtmosFlagAreNotAtmos() {
        // FFmpeg's encoder writes mixing and informational metadata, and never the Atmos flag.
        for (name in listOf("eac3-51-meta.m4a", "eac3-stereo-meta.m4a", "eac3-mono.m4a", "eac3-5.1.m4a")) {
            val bytes = fixture(name).readBytes()
            assertEquals(name, false, DolbyMp4Probe.eac3FrameAtmos(frames(bytes)))
            assertFalse(name, DolbyMp4Probe.eac3FramesCarryAtmos(frames(bytes)))
            assertEquals(name, DolbyCodec.EAC3, DolbyMp4Probe.probe(bytes)!!.codec)
        }
    }

    @Test fun theAtmosFlagInTheFrameMakesItAtmos() {
        // 5.1 with mixing metadata (dmixmod, centre and surround levels, LFE flag, the
        // program fields) and informational metadata (with production info): addbsie is
        // bit 90 of the frame, counted by hand from the E-AC-3 header layout.
        val frame = frames(fixture("eac3-51-meta.m4a").readBytes())
        assertEquals(true, DolbyMp4Probe.eac3FrameAtmos(withAtmosBits(frame, 90, flag = true)))
        assertEquals(false, DolbyMp4Probe.eac3FrameAtmos(withAtmosBits(frame, 90, flag = false)))
    }

    @Test fun aFileWhoseDec3LeavesTheFlagOutIsAtmosByItsFrames() {
        val bytes = fixture("eac3-51-meta.m4a").readBytes()
        val mdat = indexOf(bytes, "mdat".toByteArray()) + 4
        // Only the first frame changes (its last bytes of audio drop off; the header is what is read),
        // and everything after it, moov included, stays where it was.
        val first = frames(bytes)
        val frameBytes = ((((first[2].toInt() and 0x07) shl 8) or (first[3].toInt() and 0xFF)) + 1) * 2
        val atmos = withAtmosBits(first, 90, flag = true).copyOf(frameBytes)
        val patched = bytes.copyOf().also { atmos.copyInto(it, mdat) }
        assertEquals(DolbyCodec.EAC3_JOC, DolbyMp4Probe.probe(patched)!!.codec)
    }

    @Test fun notEac3FramesAreNotRead() {
        assertNull(DolbyMp4Probe.eac3FrameAtmos("not a frame at all".toByteArray()))
        assertFalse(DolbyMp4Probe.eac3FramesCarryAtmos(ByteArray(32)))
    }

    // -- building boxes --------------------------------------------------------

    private fun mp4(entry: ByteArray): ByteArray =
        box("ftyp", "isom".toByteArray() + ByteArray(4)) +
            box("moov", box("trak", box("mdia", hdlr("soun") + box("minf", box("stbl", stsd(entry)))))) +
            box("mdat", ByteArray(32))

    private fun hdlr(type: String) = box("hdlr", ByteArray(8) + type.toByteArray() + ByteArray(12))

    private fun stsd(entry: ByteArray) = box("stsd", ByteArray(4) + int(1) + entry)

    /** An AudioSampleEntry: 28 bytes (2 channels, 48 kHz), then its boxes. */
    private fun sampleEntry(type: String, children: ByteArray): ByteArray {
        val fixed = ByteArray(28)
        fixed[7] = 1 // data_reference_index
        fixed[17] = 2 // channelcount
        fixed[19] = 16 // samplesize
        val rate = 48_000 shl 16
        for (i in 0 until 4) fixed[24 + i] = (rate ushr (24 - 8 * i)).toByte()
        return box(type, fixed + children)
    }

    /** One independent 5.1 substream at 48 kHz, then reserved + the JOC flag + a complexity index. */
    private fun dec3(joc: Boolean): ByteArray = byteArrayOf(
        0x08, 0x00, // data_rate 256, num_ind_sub 0
        0x20, 0x0F, 0x00, // fscod 0, bsid 16, acmod 7, lfeon 1, num_dep_sub 0
        if (joc) 0x01 else 0x00, 0x10,
    )

    private fun box(type: String, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(int(8 + body.size)); write(type.toByteArray()); write(body)
    }.toByteArray()

    private fun int(value: Int) = byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())

    private fun readInt(bytes: ByteArray, at: Int) =
        ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int =
        (0..haystack.size - needle.size).first { i -> needle.indices.all { haystack[i + it] == needle[it] } }
}
