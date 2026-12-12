package com.harmony.feature.downloads

import android.net.Uri
import com.harmony.domain.library.dolby.DolbyCodec
import com.harmony.domain.library.dolby.DolbyVersion
import com.harmony.domain.library.dolby.DolbyVersionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** With Dolby off and not asked for, an album or Discover song gets no Dolby step and no "No Dolby Atmos" note. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DolbyCompanionOffTest {
    private class Versions(private val wanted: Boolean, private val decodes: Boolean) : DolbyVersionRepository {
        override val versions: StateFlow<Map<String, DolbyVersion>> = MutableStateFlow(emptyMap())
        override val playable: StateFlow<Map<String, DolbyVersion>> = MutableStateFlow(emptyMap())
        override fun canDecode(codec: DolbyCodec) = decodes
        override suspend fun downloadsWanted() = wanted
        override suspend fun record(version: DolbyVersion) = Unit
        override suspend fun forget(uri: String) = Unit
    }

    private fun companion(versions: DolbyVersionRepository): DolbyCompanionDownloads {
        val context = RuntimeEnvironment.getApplication()
        val engine = SpotiFlacDownloadEngine(context)
        return DolbyCompanionDownloads(engine, MusicDownloadRepository(context) { engine }, versions, DolbyAvailabilityCache(context))
    }

    private fun fetch(versions: DolbyVersionRepository, asked: Boolean = false): DolbyCompanionDownloads.Outcome = runBlocking {
        var progressed = false
        companion(versions).fetch(
            IdentifiedTrack("Artist", "Song", "Song"), Uri.parse("content://song/1"), "Song.flac", emptyList(),
            SpotiFlacRequestOwner.ALBUM_DOWNLOAD, asked,
        ) { progressed = true }.also { assertTrue("the engine was asked for Dolby", !progressed) }
    }

    @Test
    fun offInSettingsMeansNoDolbyStepAndNoNote() {
        val outcome = fetch(Versions(wanted = false, decodes = true))
        assertNull(outcome.version)
        assertNull("an album song got a Dolby note though Dolby is off", outcome.note)
    }

    @Test
    fun aPhoneWithoutADecoderAlsoGetsNoNoteWhenNotAsked() {
        val outcome = fetch(Versions(wanted = false, decodes = false))
        assertNull(outcome.version)
        assertNull(outcome.note)
    }

    @Test
    fun askedOnAPhoneWithoutADecoderStillSaysWhy() {
        val outcome = fetch(Versions(wanted = false, decodes = false), asked = true)
        assertNull(outcome.version)
        assertTrue(outcome.note.orEmpty().contains("no Dolby decoder"))
    }
}
