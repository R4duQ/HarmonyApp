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
