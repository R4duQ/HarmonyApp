package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.queue.DownloadPlanner.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** R3: the lossless sources first, Soulseek only when connected and they had nothing, YouTube never on its own. */
class DownloadPlannerTest {
    private val notFound = DownloadReason.Failed(DownloadReason.Problem.NOT_FOUND)

    @Test fun eachKindStartsOnItsOwnRoute() {
        assertEquals(Route.LOSSLESS, DownloadPlanner.first(DownloadJobKind.AUTO))
        assertEquals(Route.LOSSLESS, DownloadPlanner.first(DownloadJobKind.LOSSLESS))
        assertEquals(Route.ATMOS, DownloadPlanner.first(DownloadJobKind.ATMOS))
        assertEquals(Route.SOULSEEK, DownloadPlanner.first(DownloadJobKind.SOULSEEK))
        assertEquals(Route.YOUTUBE, DownloadPlanner.first(DownloadJobKind.YOUTUBE))
        assertEquals(Route.DIRECT_FLAC, DownloadPlanner.first(DownloadJobKind.DIRECT_FLAC))
    }

    @Test fun harmonyTriesSoulseekWhenTheLosslessSourcesHadNothing() {
        assertEquals(Route.SOULSEEK, DownloadPlanner.next(DownloadJobKind.AUTO, Route.LOSSLESS, notFound, soulseekConnected = true))
    }

    @Test fun notWhenSoulseekIsNotConnected() {
        assertNull(DownloadPlanner.next(DownloadJobKind.AUTO, Route.LOSSLESS, notFound, soulseekConnected = false))
    }

    @Test fun notWhenTheListenerChoseTheSource() {
        assertNull(DownloadPlanner.next(DownloadJobKind.LOSSLESS, Route.LOSSLESS, notFound, soulseekConnected = true))
    }

    @Test fun waitsAndOtherFailuresStayOnTheRoute() {
        listOf(
            DownloadReason.NeedsCheck("tidal", null),
            DownloadReason.Slowed("tidal", 1),
            DownloadReason.Offline,
            DownloadReason.Failed(DownloadReason.Problem.TIMEOUT),
            DownloadReason.Failed(DownloadReason.Problem.DISK_FULL),
        ).forEach { assertNull("$it", DownloadPlanner.next(DownloadJobKind.AUTO, Route.LOSSLESS, it, soulseekConnected = true)) }
    }

    @Test fun afterSoulseekThereIsNothingElseYouTubeIsNeverChosen() {
        val nothing = DownloadReason.Failed(DownloadReason.Problem.SOULSEEK_NO_RESULTS)
        assertNull(DownloadPlanner.next(DownloadJobKind.AUTO, Route.SOULSEEK, nothing, soulseekConnected = true))
    }

    @Test fun theFormatAskedForWinsOverTheCeiling() {
        assertEquals(SpotiFlacOutputFormat.MP3_320, DownloadPlanner.format(SpotiFlacOutputFormat.MP3_320, SpotiFlacOutputFormat.FLAC_HI_RES_96))
        assertEquals(SpotiFlacOutputFormat.FLAC_HI_RES_96, DownloadPlanner.format(null, SpotiFlacOutputFormat.FLAC_HI_RES_96))
    }

    @Test fun soulseekIsAskedForArtistAndTitle() {
        assertEquals("Daft Punk Get Lucky", DownloadPlanner.soulseekQuery(" Daft Punk ", "Get Lucky"))
        assertEquals("Get Lucky", DownloadPlanner.soulseekQuery("", "Get Lucky"))
    }
}
