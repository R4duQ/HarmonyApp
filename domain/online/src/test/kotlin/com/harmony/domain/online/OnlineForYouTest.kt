package com.harmony.domain.online

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class OnlineForYouTest {
    private fun track(id: String, title: String, artist: String, kind: CatalogKind = CatalogKind.SONG) =
        CatalogTrack(id, title, listOf(artist), null, null, 200_000, kind, null, null)

    private class Catalog(
        val found: List<CatalogTrack> = emptyList(),
        val radios: Map<String, CatalogResult<List<CatalogTrack>>> = emptyMap(),
    ) : OnlineCatalog {
        val asked = mutableListOf<String>()
        override suspend fun searchSongs(query: String, limit: Int): CatalogResult<List<CatalogTrack>> { asked += query; return CatalogResult.Ok(found) }
        override suspend fun radio(videoId: String, limit: Int) = radios.getValue(videoId).also { asked += videoId }
    }

    @Test fun nothingListenedAsksNothing() = runTest {
        val catalog = Catalog()
        assertEquals(CatalogResult.Ok(ForYou(emptyList())), OnlineForYou(catalog).recommend(emptyList()))
        assertEquals(emptyList<String>(), catalog.asked)
    }

    @Test fun radiosTakeTurnsAndHeardSongsAreLeftOut() = runTest {
        val a = ListenedSong("One", "Ana", "a")
        val b = ListenedSong("Two", "Bo")
        val catalog = Catalog(
            found = listOf(track("x", "Two", "Someone Else"), track("b", "Two", "Bo")),
            radios = mapOf(
                "a" to CatalogResult.Ok(listOf(track("a", "One", "Ana"), track("a1", "Alpha", "Cy"), track("a2", "Talk", "Cy", CatalogKind.PODCAST_EPISODE))),
                "b" to CatalogResult.Ok(listOf(track("b1", "Beta", "Di"), track("b2", "Alpha", "Cy"), track("b3", "Gamma", "Di"))),
            ),
        )
        val forYou = OnlineForYou(catalog) { 0L }
        val picks = forYou.recommend(listOf(a, b)).valueOrNull()!!
        val tracks = picks.tracks
        assertEquals("Ana", picks.because)
        assertEquals(listOf("b1", "a1", "b3"), tracks.map { it.videoId })
        // The same listening asks once.
        forYou.recommend(listOf(a, b))
        assertEquals(listOf("Bo Two", "a", "b"), catalog.asked.sorted())
    }

    @Test fun whatQuickPicksHaveNoRoomForMakesAMixForEachArtist() = runTest {
        fun radio(p: String) = CatalogResult.Ok(listOf(track("$p-self", "One $p", p)) + (1..15).map { track("$p$it", "$p song $it", "$p friend ${it % 6}") })
        val listened = listOf(ListenedSong("One Ana", "Ana", "a"), ListenedSong("Other", "Ana", "a2"), ListenedSong("One Bo", "Bo", "b"), ListenedSong("One Cy", "Cy", "c"))
        val catalog = Catalog(radios = mapOf("a" to radio("Ana"), "b" to radio("Bo"), "c" to radio("Cy")))
        val picks = OnlineForYou(catalog).recommend(listened).valueOrNull()!!
        assertEquals("different artists before a second song of one", listOf("a", "b", "c"), catalog.asked)
        assertEquals(listOf("Ana", "Bo", "Cy"), picks.mixes.map { it.artist })
        val all = picks.tracks + picks.mixes.flatMap { it.tracks }
        assertEquals("no song twice", all.size, all.map { it.videoId }.toSet().size)
        assertEquals("what was heard is not suggested", emptyList<String>(), all.map { it.videoId }.filter { it.endsWith("self") })
    }

    @Test fun aPickedArtistStartsFromASongOfTheirs() = runTest {
        val catalog = Catalog(
            found = listOf(track("x", "Bo", "Someone Else"), track("b", "Two", "Bo")),
            radios = mapOf("b" to CatalogResult.Ok(listOf(track("b1", "Beta", "Di")))),
        )
        val picks = OnlineForYou(catalog).recommend(listOf(ListenedSong("", "Bo"))).valueOrNull()!!
        assertEquals("Bo", picks.because)
        assertEquals(listOf("b1"), picks.tracks.map { it.videoId })
        assertEquals(listOf("Bo", "b"), catalog.asked)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun onASlowConnectionTheRadiosComeTogetherAndTheFirstIsShown() = runTest {
        val waits = mapOf("a" to 5_000L, "b" to 2_000L, "c" to 6_000L)
        val slow = object : OnlineCatalog {
            override suspend fun searchSongs(query: String, limit: Int) = CatalogResult.Ok(emptyList<CatalogTrack>())
            override suspend fun radio(videoId: String, limit: Int): CatalogResult<List<CatalogTrack>> {
                delay(waits.getValue(videoId)); return CatalogResult.Ok(listOf(track("$videoId-1", "Song $videoId", "By $videoId")))
            }
        }
        val listened = listOf(ListenedSong("One", "Ana", "a"), ListenedSong("Two", "Bo", "b"), ListenedSong("Three", "Cy", "c"))
        val shown = mutableListOf<Pair<Long, ForYou>>()
        val all = OnlineForYou(slow).recommend(listened) { shown += currentTime to it }.valueOrNull()!!
        assertEquals("the slowest one, not all of them in turn", 6_000L, currentTime)
        assertEquals(listOf(2_000L to "Bo"), shown.map { it.first to it.second.because })
        assertEquals("in the order listened to", listOf("a-1", "b-1", "c-1"), all.tracks.map { it.videoId })
        assertEquals("Ana", all.because)
    }

    @Test fun offlineIsSaidOnlyWhenNothingCame() = runTest {
        val down = CatalogResult.Failed(CatalogFailure.Offline)
        val one = CatalogResult.Ok(listOf(track("a1", "Alpha", "Cy")))
        val a = ListenedSong("One", "Ana", "a")
        val b = ListenedSong("Two", "Bo", "b")
        assertEquals(down, OnlineForYou(Catalog(radios = mapOf("a" to down))).recommend(listOf(a)))
        assertEquals(1, OnlineForYou(Catalog(radios = mapOf("a" to down, "b" to one))).recommend(listOf(a, b)).valueOrNull()?.tracks?.size)
        assertEquals("what gave nothing is not named", "Bo", OnlineForYou(Catalog(radios = mapOf("a" to down, "b" to one))).recommend(listOf(a, b)).valueOrNull()?.because)
    }
}
