package com.harmony.domain.online

import com.harmony.domain.library.discovery.TrackIdentity
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select

/** A song the person listened to; [videoId] when it came from YouTube Music itself. With no title, any song by [artist]: one they picked. */
data class ListenedSong(val title: String, val artist: String, val videoId: String? = null)

/** Songs that go with [artist]. */
data class ArtistMix(val artist: String, val tracks: List<CatalogTrack>)

/**
 * Songs to play next, the artist of the listened song the first of them came
 * from, and for each artist started from, the songs [tracks] had no room for.
 */
data class ForYou(val tracks: List<CatalogTrack>, val because: String? = null, val mixes: List<ArtistMix> = emptyList())

/**
 * Songs to play next for someone, from what they listened to lately: the
 * YouTube Music radios of their newest songs, taken in turns. Needs no
 * library: a song played online counts as much as a file on the phone.
 */
class OnlineForYou(private val catalog: OnlineCatalog, private val clock: () -> Long = System::currentTimeMillis) {
    private data class Answer(val seeds: List<ListenedSong>, val at: Long, val picks: ForYou)

    @Volatile private var last: Answer? = null

    /**
     * [listened], newest first. Empty when there is nothing to go by. The radios are asked for together;
     * when one comes before the others, [onFirst] gets what it alone gives.
     */
    suspend fun recommend(listened: List<ListenedSong>, onFirst: (ForYou) -> Unit = {}): CatalogResult<ForYou> {
        val songs = listened.filter { it.title.isNotBlank() || it.artist.isNotBlank() }.distinctBy { key(it.artist, it.title) }
        // Different artists first: an album played through is one place to start from, not all of them.
        val seeds = (songs.distinctBy { TrackIdentity.normalize(it.artist) } + songs).distinct().take(SEEDS)
        if (seeds.isEmpty()) return CatalogResult.Ok(ForYou(emptyList()))
        last?.takeIf { it.seeds == seeds && clock() - it.at < TTL_MS }?.let { return CatalogResult.Ok(it.picks) }

        val answers = coroutineScope {
            val asked = seeds.map { async { radioOf(it) } }
            if (asked.size > 1) {
                val first = select { asked.forEach { answer -> answer.onAwait { it } } }.valueOrNull()
                if (first != null && first.tracks.isNotEmpty() && asked.any { !it.isCompleted }) onFirst(picks(listOf(first), listened))
            }
            asked.awaitAll()
        }
        val failure = answers.firstNotNullOfOrNull { (it as? CatalogResult.Failed)?.failure }
        val radios = answers.mapNotNull { it.valueOrNull() }
        if (radios.isEmpty()) return failure?.let { CatalogResult.Failed(it) } ?: CatalogResult.Ok(ForYou(emptyList()))
        val picks = picks(radios, listened)
        // A half answer is shown, and asked for again next time.
        if (failure == null) last = Answer(seeds, clock(), picks)
        return CatalogResult.Ok(picks)
    }

    /** The radio of [seed]; null when the catalog doesn't have the song. */
    private suspend fun radioOf(seed: ListenedSong): CatalogResult<ArtistMix?> {
        val id = seed.videoId ?: when (val found = catalog.searchSongs("${seed.artist} ${seed.title}".trim(), 5)) {
            is CatalogResult.Ok -> found.value.firstOrNull { it.kind == CatalogKind.SONG && sameSong(it, seed) }?.videoId
            is CatalogResult.Failed -> return found
        } ?: return CatalogResult.Ok(null)
        return when (val radio = catalog.radio(id)) {
            is CatalogResult.Ok -> CatalogResult.Ok(ArtistMix(seed.artist, radio.value))
            is CatalogResult.Failed -> radio
        }
    }

    private fun picks(radios: List<ArtistMix>, listened: List<ListenedSong>): ForYou {
        val heard = listened.mapTo(HashSet()) { key(it.artist, it.title) }
        val perArtist = HashMap<String, Int>()
        val tracks = (0 until radios.maxOf { it.tracks.size }).flatMap { i -> radios.mapNotNull { it.tracks.getOrNull(i) } }
            .filter { it.kind == CatalogKind.SONG && it.playable != false }
            .filter { heard.add(key(it)) }
            .filter { perArtist.merge(TrackIdentity.normalize(it.artists.firstOrNull().orEmpty()), 1, Int::plus)!! <= PER_ARTIST }
            .take(SHOWN)
        val shown = (listened.map { key(it.artist, it.title) } + tracks.map(::key)).toHashSet()
        val mixes = radios.filter { it.artist.isNotBlank() }.groupBy { TrackIdentity.normalize(it.artist) }.values.map { same ->
            ArtistMix(same.first().artist, same.flatMap { it.tracks }.filter { it.kind == CatalogKind.SONG && it.playable != false && shown.add(key(it)) })
        }.filter { it.tracks.isNotEmpty() }
        return ForYou(tracks, radios.firstOrNull { it.tracks.isNotEmpty() }?.artist?.takeIf { it.isNotBlank() }, mixes)
    }

    private fun sameSong(track: CatalogTrack, seed: ListenedSong): Boolean {
        val want = TrackIdentity.of(seed.title, seed.artist)
        val have = TrackIdentity.of(track.title, track.artists.firstOrNull().orEmpty())
        if (seed.title.isBlank()) return track.artists.any { TrackIdentity.normalize(it) == TrackIdentity.normalize(seed.artist) }
        return want.title == have.title && want.artist == have.artist
    }

    private fun key(track: CatalogTrack): String = key(track.artists.firstOrNull().orEmpty(), track.title)

    private fun key(artist: String, title: String): String = TrackIdentity.of(title, artist).let { "${it.artist}|${it.title}" }

    private companion object {
        const val SEEDS = 3
        const val PER_ARTIST = 3
        const val SHOWN = 20
        const val TTL_MS = 60L * 60 * 1000
    }
}
