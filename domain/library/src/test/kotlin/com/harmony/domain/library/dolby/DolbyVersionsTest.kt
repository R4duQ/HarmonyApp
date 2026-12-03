package com.harmony.domain.library.dolby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DolbyVersionsTest {

    private val atmos = DolbyVersion("content://media/external/audio/media/42", "content://media/external/audio/media/90", DolbyCodec.EAC3_JOC)
    private val ac4 = DolbyVersion("content://media/external/audio/media/43", "content://media/external/audio/media/91", DolbyCodec.AC4)
    private val all = listOf(atmos, ac4).associateBy { DolbyKeys.song(it.songUri) }

    @Test fun aSongPlaysItsVersionOnlyWhenThePhoneCanDecodeIt() {
        val eac3Only = DolbyDecoders { it == DolbyCodec.EAC3_JOC }
        assertEquals(setOf(DolbyKeys.song(atmos.songUri)), DolbyChoice.playable(all, enabled = true, eac3Only).keys)
        assertTrue(DolbyChoice.playable(all, enabled = true) { false }.isEmpty())
    }

    @Test fun switchedOffEverySongPlaysItsOwnFile() {
        assertTrue(DolbyChoice.playable(all, enabled = false) { true }.isEmpty())
    }

    @Test fun theSameMediaStoreFileUnderEitherVolumeNameIsOneSong() {
        // Saved by a download as "external", listed by the scan as "external_primary".
        assertEquals(
            DolbyKeys.song("content://media/external/audio/media/42"),
            DolbyKeys.song("content://media/external_primary/audio/media/42"),
        )
        assertFalse(DolbyKeys.song("content://media/external/audio/media/42") == DolbyKeys.song("content://media/external/audio/media/420"))
        // Anything else is its own key.
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2Fa.flac"
        assertEquals(tree, DolbyKeys.song(tree))
    }

    @Test fun theScanLeavesOutOnlyHarmonysDolbyFolders() {
        assertTrue(DolbyFolders.contains("external_primary/Music/Harmony/Dolby Atmos/Artist/Album"))
        assertTrue(DolbyFolders.contains("external_primary/Music/Harmony/Dolby Atmos"))
        assertTrue(DolbyFolders.contains("primary:Music/Downloads/Harmony Dolby Atmos/Artist"))
        assertFalse(DolbyFolders.contains("external_primary/Music/Harmony/Downloads/Artist/Album"))
        // A listener's own folder of Atmos music stays in the library.
        assertFalse(DolbyFolders.contains("external_primary/Music/Dolby Atmos"))
        assertFalse(DolbyFolders.contains("primary:Music/Dolby Atmos/Artist"))
        assertFalse(DolbyFolders.contains(""))
    }

    @Test fun labels() {
        assertEquals("Dolby Atmos", DolbyCodec.EAC3_JOC.label)
        assertEquals("Dolby Atmos", DolbyCodec.AC4.label)
        assertEquals("Dolby Digital Plus", DolbyCodec.EAC3.label)
        assertFalse(DolbyCodec.EAC3.isAtmos)
        assertEquals(DolbyCodec.AC4, DolbyCodec.fromName("AC4"))
        assertEquals(null, DolbyCodec.fromName("nope"))
    }
}
