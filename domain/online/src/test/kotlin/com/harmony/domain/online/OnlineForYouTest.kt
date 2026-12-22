package com.harmony.domain.online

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
        assertEquals(listOf("a", "Bo Two", "b"), catalog.asked)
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
