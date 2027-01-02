package com.harmony.playback.service.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import com.harmony.domain.playback.OnlineStreams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.concurrent.thread

/** A song laid out as YouTube's (its index in front, then fragments), read by the player's own extractor while it is still coming. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class OnlineStreamDataSourceTest {
    @get:Rule val folder = TemporaryFolder()
    private val song = javaClass.getResource("/fragmented.m4a")!!.readBytes()
    private val path get() = File(File(folder.root, "online-mix").apply { mkdirs() }, "aaaaaaaaaaa.m4a")
    /** As on the phone, on a Windows computer too. */
    private fun fileUri(file: File) = Uri.Builder().scheme("file").authority("")
        .path("/" + file.invariantSeparatorsPath.removePrefix("/")).build()
    private val uri get() = fileUri(path)
    private fun source() = OnlineStreamDataSource.Factory(FileDataSource.Factory()).createDataSource()

    private class Heard : ExtractorOutput, TrackOutput {
        val times = mutableListOf<Long>()
        var seekMap: SeekMap? = null
        var format: Format? = null
        override fun track(id: Int, type: Int): TrackOutput = this
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) { this.seekMap = seekMap }
        override fun format(format: Format) { this.format = format }
        override fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int = input.read(ByteArray(length), 0, length)
        override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) = data.skipBytes(length)
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) { times += timeUs }
    }

    /** What the player's loader does: reads to the end, or to [until] samples. */
    private fun Extractor.load(source: OnlineStreamDataSource, uri: Uri, from: Long, heard: Heard, until: Int = Int.MAX_VALUE) {
        val length = source.open(DataSpec(uri, from, C.LENGTH_UNSET.toLong()))
        val input = DefaultExtractorInput(source, from, length)
        try { while (heard.times.size < until && read(input, PositionHolder()) != Extractor.RESULT_END_OF_INPUT) Unit } finally { source.close() }
    }

    @Test fun aSongOnASlowConnectionPlaysAndSeeksWhileItComes() {
        val part = File(folder.root, "source.140.m4a.part")
        val stream = OnlineStreams.Stream { part.takeIf { it.isFile } }
        OnlineStreams.put(uri.path!!, stream)
        val uri = uri
        val source = source() as OnlineStreamDataSource
        val writer = thread {
            for (piece in song.toList().chunked(song.size / 20)) { Thread.sleep(60); part.appendBytes(piece.toByteArray()) }
            // Renamed once nobody reads it here: Windows does not rename an open file.
        }
        val heard = Heard()
        val extractor = FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED).apply { init(heard) }
        extractor.load(source, uri, 0, heard, until = 100)
        assertTrue("started before all of it came", writer.isAlive)
        assertEquals("audio/mp4a-latm", heard.format!!.sampleMimeType)
        assertEquals("the length is known at once", 20.0, heard.seekMap!!.durationUs / 1e6, 0.2)
        // To a place that has not come yet.
        val to = heard.seekMap!!.getSeekPoints(14_000_000).first
        assertTrue("not there yet", part.length() < to.position)
        heard.times.clear()
        extractor.seek(to.position, to.timeUs)
        thread { writer.join(); Thread.sleep(100); stream.whole = File(folder.root, "source.140.m4a") }
        extractor.load(source, uri, to.position, heard)
        assertEquals("from the fragment sought to the end", listOf(to.timeUs / 1e6, 20.0).map { Math.round(it) }, listOf(heard.times.first() / 1e6, heard.times.last() / 1e6).map { Math.round(it) })

        // The finished file takes its place: who opened the download goes on with it, a new player reads the file.
        assertTrue(part.renameTo(stream.whole!!))
        OnlineStreams.finish(uri.path!!, stream)
        path.writeBytes(ByteArray(10))
        assertEquals(song.size.toLong(), source.open(DataSpec(uri)))
        source.close()
        val later = source()
        assertEquals(10L, later.open(DataSpec(uri)))
        later.close()
    }

    @Test fun theMp3ExtractorReadsAndSeeksBeforeTheFileIsComplete() {
        // MPEG-1 Layer III, 256 kbps at 32 kHz. Each silent test frame is exactly 1152 bytes.
        val frame = ByteArray(1152).also {
            it[0] = 0xff.toByte()
            it[1] = 0xfb.toByte()
            it[2] = 0xd8.toByte()
        }
        val file = File(path.parentFile, "bbbbbbbbbbb.0123456789abcdef.256.mp3")
        val uri = fileUri(file)
        val part = File(file.path + ".part")
        part.outputStream().use { out -> repeat(60) { out.write(frame) } }
        val stream = OnlineStreams.Stream { part }.apply { expectedLength = frame.size * 500L }
        OnlineStreams.put(uri.path!!, stream)
        val source = source() as OnlineStreamDataSource
        val heard = Heard()
        val extractor = Mp3Extractor().apply { init(heard) }
        try {
            extractor.load(source, uri, 0, heard, until = 20)
            assertEquals("audio/mpeg", heard.format!!.sampleMimeType)
            assertEquals(18.0, heard.seekMap!!.durationUs / 1e6, 0.1)
            val to = heard.seekMap!!.getSeekPoints(12_000_000).first
            assertTrue(part.length() < to.position)
            heard.times.clear()
            extractor.seek(to.position, to.timeUs)
            val writer = thread {
                Thread.sleep(100)
                part.appendBytes(ByteArray(frame.size * 440) { frame[it % frame.size] })
            }
            extractor.load(source, uri, to.position, heard)
            writer.join()
            assertEquals(12.0, heard.times.first() / 1e6, 0.1)
            assertEquals(18.0, heard.times.last() / 1e6, 0.1)
            assertTrue(part.renameTo(file))
            stream.whole = file
        } finally {
            OnlineStreams.finish(uri.path!!, stream)
            extractor.release()
        }
        val later = source()
        assertEquals(file.length(), later.open(DataSpec(uri)))
        later.close()
    }

    @Test fun aDownloadThatStopsIsAnError() {
        val part = File(folder.root, "source.140.m4a.part").apply { writeBytes(song.copyOf(1_000)) }
        OnlineStreams.put(uri.path!!, OnlineStreams.Stream { part }.apply { over = true })
        val source = source()
        source.open(DataSpec(uri))
        assertEquals(1_000, source.read(ByteArray(2_000), 0, 2_000))
        assertThrows(DataSourceException::class.java) { source.read(ByteArray(2_000), 0, 2_000) }
        source.close()
    }

    @Test fun otherFilesAreReadAsBefore() {
        val file = folder.newFile("song.mp3").apply { writeBytes(song) }
        val source = source()
        assertEquals(song.size.toLong(), source.open(DataSpec(Uri.fromFile(file))))
        source.close()
    }
}
