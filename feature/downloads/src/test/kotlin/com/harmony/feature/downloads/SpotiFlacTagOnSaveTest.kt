package com.harmony.feature.downloads

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * A downloaded FLAC is written once on its way into the library, tagged as it
 * goes (StagedFlacTags, FlacMetadataWriter.write): every tag the runtime used
 * to embed, the same audio, and an album's genre, label and copyright sent
 * with its other songs (SpotiFlacAlbumExtras).
 */
class SpotiFlacTagOnSaveTest {
    @get:Rule val folder = TemporaryFolder()

    private val runtimeAnswer = mapOf(
        "genre" to "Electronic", "label" to "Night Records", "copyright" to "℗ 2013 Night Records",
        "composer" to "A. Writer", "comment" to "", "upc" to "0602537000000", "album_type" to "compilation",
    )

    @Test fun writingIntoTheLibraryIsTheSameFileAsTaggingInStaging() {
        val pcm = TestFlac.pcm(9_000, seed = 11)
        val source = File(folder.root, "Artist - Song.flac").apply {
            writeBytes(TestFlac.encode(pcm, listOf("TITLE=provider", "LABEL=Old Label", "UPC=1", "REPLAYGAIN_TRACK_GAIN=-3 dB")))
        }
        val tags = FlacMetadataWriter.Tags(
            title = "Song", artist = "Artist", album = "Night Drive", albumArtist = "Various Artists",
            trackNumber = 3, totalTracks = 9, date = "2013-05-17",
            extra = SpotiFlacResponseTags.extra({ runtimeAnswer[it].orEmpty() }, explicit = true),
        )
        val cover = FlacMetadataWriter.Artwork(ByteArray(2_000) { 7 }, "image/jpeg", 600, 600, 24)

        val inStaging = File(folder.root, "tagged.flac")
        assertTrue(FlacMetadataWriter.rewrite(source, inStaging, tags, cover))
        val intoLibrary = ByteArrayOutputStream()
        assertTrue(FlacMetadataWriter.write(source, intoLibrary, tags, cover))
        assertArrayEquals("the same bytes either way", inStaging.readBytes(), intoLibrary.toByteArray())
        assertEquals(intoLibrary.size().toLong(), FlacMetadataWriter.prepare(source, tags, cover)!!.length)

        val after = TestFlac.decode(intoLibrary.toByteArray())
        assertEquals(listOf("Song"), after.comment("TITLE"))
        assertEquals(listOf("Electronic"), after.comment("GENRE"))
        // The runtime's names, and no older spelling left beside them.
        assertEquals(listOf("Night Records"), after.comment("ORGANIZATION"))
        assertTrue(after.comment("LABEL").isEmpty())
        assertEquals(listOf("0602537000000"), after.comment("BARCODE"))
        assertTrue(after.comment("UPC").isEmpty())
        assertEquals(listOf("℗ 2013 Night Records"), after.comment("COPYRIGHT"))
        assertEquals(listOf("A. Writer"), after.comment("COMPOSER"))
        assertEquals(listOf("1"), after.comment("ITUNESADVISORY"))
        assertEquals(listOf("compilation"), after.comment("RELEASETYPE"))
        assertEquals(listOf("1"), after.comment("COMPILATION"))
        assertTrue("a blank answer writes nothing", after.comment("COMMENT").isEmpty())
        assertEquals(listOf("-3 dB"), after.comment("REPLAYGAIN_TRACK_GAIN"))
        assertEquals(1, after.pictures.size)
        assertArrayEquals("the same audio", pcm, after.samples)
        assertEquals(after.declaredMd5, after.decodedMd5)
    }

    @Test fun somethingThatIsNotFlacIsNotWritten() {
        val notFlac = File(folder.root, "x.flac").apply { writeText("ID3 not flac at all") }
        val out = ByteArrayOutputStream()
        assertFalse(FlacMetadataWriter.write(notFlac, out, FlacMetadataWriter.Tags(title = "T"), null))
        assertEquals("nothing half written", 0, out.size())
        assertNull(FlacMetadataWriter.prepare(File(folder.root, "tiny.flac").apply { writeBytes(byteArrayOf(0x66, 0x4C)) }, FlacMetadataWriter.Tags(title = "T"), null))
    }

    @Test fun pendingTagsAreFoundByTheFileHoweverItIsSpelled() {
        val file = File(folder.newFolder("job"), "song.flac").apply { writeBytes(byteArrayOf(1)) }
        val tags = FlacMetadataWriter.Tags(title = "T", artist = "A")
        StagedFlacTags.put(file, tags, null)
        val sameFile = File(File(file.parentFile, "../job"), "song.flac")
        assertEquals("T", StagedFlacTags.peek(sameFile)?.tags?.title)
        StagedFlacTags.forget(sameFile)
        assertNull(StagedFlacTags.peek(file))
    }

    @Test fun anAlbumsGenreLabelAndCopyrightAreSentWithItsOtherSongs() {
        val extras = SpotiFlacAlbumExtras(kept = 2)
        assertNull("nothing known before a song comes back", extras.known("Night Drive", "Various Artists"))

        extras.remember("Night Drive", "Various Artists", genre = "Electronic", label = "Night Records", copyright = "")
        assertEquals(SpotiFlacAlbumExtras.Extras("Electronic", "Night Records", ""), extras.known("night drive ", "VARIOUS ARTISTS"))
        // A later song fills what was missing and never blanks what was known.
        extras.remember("Night Drive", "Various Artists", genre = "", label = "", copyright = "℗ 2013")
        assertEquals(SpotiFlacAlbumExtras.Extras("Electronic", "Night Records", "℗ 2013"), extras.known("Night Drive", "Various Artists"))

        assertNull("another artist's album of the same name is another album", extras.known("Night Drive", "Someone Else"))
        extras.remember("", "Artist", "Pop", "L", "C")
        assertNull("a song with no album is no album", extras.known("", "Artist"))
        extras.remember("Empty", "Artist", "", "", "")
        assertNull("nothing came back, nothing is kept", extras.known("Empty", "Artist"))

        // Only the latest albums are kept.
        extras.remember("Second", "Artist", "Pop", "", "")
        extras.remember("Third", "Artist", "Jazz", "", "")
        assertNull(extras.known("Night Drive", "Various Artists"))
        assertEquals("Jazz", extras.known("Third", "Artist")?.genre)
    }

    @Test fun theRuntimesAnswerBecomesTheTagsItWouldHaveEmbedded() {
        val tags = SpotiFlacResponseTags.extra({ mapOf("genre" to " Rock ", "label" to "null", "album_type" to "Album")[it].orEmpty() }, explicit = false)
        assertEquals(mapOf("GENRE" to "Rock", "RELEASETYPE" to "album"), tags)
    }
}
