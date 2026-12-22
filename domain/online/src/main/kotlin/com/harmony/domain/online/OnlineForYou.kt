package com.harmony.domain.online

import com.harmony.domain.library.discovery.TrackIdentity

/** A song the person listened to; [videoId] when it came from YouTube Music itself. With no title, any song by [artist]: one they picked. */
data class ListenedSong(val title: String, val artist: String, val videoId: String? = null)

/** Songs to play next, and the artist of the listened song the first of them came from. */
data class ForYou(val tracks: List<CatalogTrack>, val because: String? = null)

/**
 * Songs to play next for someone, from what they listened to lately: the
 * YouTube Music radios of their newest songs, taken in turns. Needs no
 * library: a song played online counts as much as a file on the phone.
 */
class OnlineForYou(private val catalog: OnlineCatalog, private val clock: () -> Long = System::currentTimeMillis) {
    private data class Answer(val seeds: List<ListenedSong>, val at: Long, val picks: ForYou)

    @Volatile private var last: Answer? = null

    /** [listened], newest first. Empty when there is nothing to go by. */
    suspend fun recommend(listened: List<ListenedSong>): CatalogResult<ForYou> {
        val seeds = listened.filter { it.title.isNotBlank() || it.artist.isNotBlank() }.distinctBy { key(it.artist, it.title) }.take(SEEDS)
        if (seeds.isEmpty()) return CatalogResult.Ok(ForYou(emptyList()))
        last?.takeIf { it.seeds == seeds && clock() - it.at < TTL_MS }?.let { return CatalogResult.Ok(it.picks) }

        var failure: CatalogFailure? = null
        var because: String? = null
        val radios = seeds.mapNotNull { seed ->
            val id = seed.videoId ?: when (val found = catalog.searchSongs("${seed.artist} ${seed.title}".trim(), 5)) {
                is CatalogResult.Ok -> found.value.firstOrNull { it.kind == CatalogKind.SONG && sameSong(it, seed) }?.videoId
                is CatalogResult.Failed -> { failure = found.failure; null }
            } ?: return@mapNotNull null
            when (val radio = catalog.radio(id)) {
                is CatalogResult.Ok -> radio.value.also { if (because == null && it.isNotEmpty()) because = seed.artist }
                is CatalogResult.Failed -> { failure = radio.failure; null }
            }
        }
        if (radios.isEmpty()) return failure?.let { CatalogResult.Failed(it) } ?: CatalogResult.Ok(ForYou(emptyList()))

        val heard = listened.mapTo(HashSet()) { key(it.artist, it.title) }
        val perArtist = HashMap<String, Int>()
        val tracks = (0 until radios.maxOf { it.size }).flatMap { i -> radios.mapNotNull { it.getOrNull(i) } }
            .filter { it.kind == CatalogKind.SONG && it.playable != false }
            .filter { heard.add(key(it.artists.firstOrNull().orEmpty(), it.title)) }
            .filter { perArtist.merge(TrackIdentity.normalize(it.artists.firstOrNull().orEmpty()), 1, Int::plus)!! <= PER_ARTIST }
            .take(SHOWN)
        val picks = ForYou(tracks, because?.takeIf { it.isNotBlank() })
        // A half answer is shown, and asked for again next time.
        if (failure == null) last = Answer(seeds, clock(), picks)
        return CatalogResult.Ok(picks)
    }

    private fun sameSong(track: CatalogTrack, seed: ListenedSong): Boolean {
        val want = TrackIdentity.of(seed.title, seed.artist)
        val have = TrackIdentity.of(track.title, track.artists.firstOrNull().orEmpty())
        if (seed.title.isBlank()) return track.artists.any { TrackIdentity.normalize(it) == TrackIdentity.normalize(seed.artist) }
        return want.title == have.title && want.artist == have.artist
    }

    private fun key(artist: String, title: String): String = TrackIdentity.of(title, artist).let { "${it.artist}|${it.title}" }

    private companion object {
        const val SEEDS = 3
        const val PER_ARTIST = 3
        const val SHOWN = 20
        const val TTL_MS = 60L * 60 * 1000
    }
}
