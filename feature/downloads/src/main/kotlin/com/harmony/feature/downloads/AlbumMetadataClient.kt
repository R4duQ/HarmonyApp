package com.harmony.feature.downloads

import com.harmony.core.model.Song
import com.harmony.domain.library.repository.AlbumJourney
import com.harmony.domain.library.repository.AlbumJourneyTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import javax.inject.Inject

data class AlbumEdition(
    val id: String,
    val title: String,
    val artist: String,
    val cover: String,
    /** Tracks on this edition, 0 when the search didn't say. */
    val trackCount: Int = 0,
    /** "album", "single", "ep", "compile"; "" when unknown. */
    val recordType: String = "",
    val explicit: Boolean = false,
)

private val DIGITS_ONLY = Regex("[0-9]+")
private val RELEASE_DATE_PATTERN = Regex("\\d{4}(-\\d{2}-\\d{2})?")

/** Stable identity for albums opened from Downloads, independent of engine. */
internal fun downloadsAlbumId(editionId: String): String {
    require(editionId.matches(DIGITS_ONLY)) { "Invalid album identifier" }
    return "downloads-deezer-$editionId"
}

object AlbumTrackMatcher {
    private val combiningMarks = Regex("\\p{M}+")
    private val nonAlnum = Regex("[^\\p{L}\\p{N}]+")
    private val editionSuffix = Regex("(?i)(?:\\s+[-–—]\\s*|\\s*[\\[(])(?:\\d{4}\\s+)?" +
        "(?:remaster(?:ed)?(?:\\s+\\d{4})?|deluxe(?:\\s+edition)?|expanded(?:\\s+edition)?|" +
        "(?:\\d+(?:st|nd|rd|th)?\\s+)?anniversary(?:\\s+edition)?)[\\])]?$" )

    private val BETWEEN_SUFFIXES = Regex("[)\\]]\\s*[-–—]?\\s*[(\\[]")

    private fun isAscii(value: String): Boolean {
        for (i in value.indices) {
            if (value[i].code >= 128) return false
        }
        return true
    }

    fun key(value: String): String {
        val base = if (isAscii(value)) {
            value
        } else {
            combiningMarks.replace(Normalizer.normalize(value, Normalizer.Form.NFD), "")
        }
        return nonAlnum.replace(base.lowercase(Locale.ROOT), " ").trim()
    }

    fun albumKey(value: String): String = key(withoutEdition(value))

    private fun withoutEdition(value: String): String {
        var title = value.trim()
        repeat(3) { title = editionSuffix.replace(title, "").trim() }
        return title
    }

    /** What [albumKey] leaves out of a title: "Deluxe Edition", "2022 Remaster"; null when it is the plain one. */
    fun editionSuffix(value: String): String? = value.trim().drop(withoutEdition(value).length)
        .replace(BETWEEN_SUFFIXES, " · ")
        .trim { it.isWhitespace() || it in "()[]-–—" }
        .takeIf { it.isNotBlank() }

    /** Precomputed library index for O(N + T) matching across an album's tracks. */
    class Index internal constructor(
        private val byTrackKey: Map<Pair<String, String>, List<Song>>,
    ) {
        fun match(track: AlbumJourneyTrack, albumTitle: String): Song? {
            val candidates = byTrackKey[key(track.title) to key(track.artist)] ?: return null
            val expectedAlbum = albumKey(albumTitle)
            var best: Song? = null
            var bestBitrate = Int.MIN_VALUE
            for (song in candidates) {
                if (song.durationMs > 0 &&
                    kotlin.math.abs(song.durationMs - track.durationMs) <= 4_000 &&
                    albumKey(song.album) == expectedAlbum
                ) {
                    val bitrate = song.bitrateKbps ?: 0
                    if (best == null || bitrate > bestBitrate) {
                        best = song
                        bestBitrate = bitrate
                    }
                }
            }
            return best
        }
    }

    fun index(songs: List<Song>): Index {
        val grouped = HashMap<Pair<String, String>, MutableList<Song>>(songs.size)
        for (song in songs) {
            val k = key(song.title) to key(song.artist)
            grouped.getOrPut(k) { ArrayList(2) }.add(song)
        }
        return Index(grouped)
    }

    fun match(track: AlbumJourneyTrack, albumTitle: String, songs: List<Song>): Song? {
        val trackTitleKey = key(track.title)
        val trackArtistKey = key(track.artist)
        val expectedAlbumKey = albumKey(albumTitle)
        return songs.asSequence()
            .filter { it.durationMs > 0 && kotlin.math.abs(it.durationMs - track.durationMs) <= 4_000 }
            .filter { key(it.title) == trackTitleKey && key(it.artist) == trackArtistKey }
            .filter { albumKey(it.album) == expectedAlbumKey }
            .maxByOrNull { it.bitrateKbps ?: 0 }
    }
}

/** A shared title alone is not evidence that two records are editions of the same album. */
object AlbumEditionMatcher {
    fun matching(editions: List<AlbumEdition>, title: String, artist: String, aliases: Set<String> = emptySet()): List<AlbumEdition> {
        val expectedTitle = AlbumTrackMatcher.albumKey(title)
        val primaryArtist = AlbumTrackMatcher.key(artist)
        val artists = (aliases + artist).map(AlbumTrackMatcher::key).filter { it.isNotBlank() }.toSet()
        if (expectedTitle.isBlank() || artists.isEmpty()) return emptyList()
        return editions.filter {
            AlbumTrackMatcher.albumKey(it.title) == expectedTitle && AlbumTrackMatcher.key(it.artist) in artists
        }.distinctBy { it.id }.sortedByDescending { AlbumTrackMatcher.key(it.artist) == primaryArtist }.take(8)
    }
}

/** Public album metadata only. Audio always goes through the explicitly selected engine. */
class AlbumMetadataClient @Inject constructor() {
    suspend fun searchAlbums(input: String): List<AlbumEdition> = withContext(Dispatchers.IO) {
        val text = input.trim()
        require(text.length in 2..200) { "Enter an album title and artist (2–200 characters)." }
        val query = URLEncoder.encode(text, "UTF-8")
        val data = get("https://api.deezer.com/search/album?q=$query&limit=25").getJSONArray("data")
        (0 until data.length()).map { data.getJSONObject(it) }.map { a ->
            AlbumEdition(a.getLong("id").toString(), a.optString("title"),
                a.optJSONObject("artist")?.optString("name").orEmpty(), a.optString("cover_big"),
                trackCount = a.optInt("nb_tracks", 0).coerceAtLeast(0),
                recordType = a.optString("record_type").takeIf { it.length in 1..20 }.orEmpty(),
                explicit = a.optBoolean("explicit_lyrics", false))
        }.filter { it.title.isNotBlank() && it.artist.isNotBlank() }.distinctBy { it.id }.take(25)
    }

    suspend fun search(title: String, artist: String, artistAliases: Set<String> = emptySet()): List<AlbumEdition> {
        val editions = searchAlbums("$artist $title".take(200))
        return AlbumEditionMatcher.matching(editions, title, artist, artistAliases)
    }

    /** The edition behind a pasted Deezer album link (R5), or null when Deezer has none. */
    suspend fun edition(deezerAlbumId: String): AlbumEdition? = withContext(Dispatchers.IO) {
        if (!deezerAlbumId.matches(DIGITS_ONLY)) return@withContext null
        val a = runCatching { get("https://api.deezer.com/album/$deezerAlbumId") }.getOrNull() ?: return@withContext null
        AlbumEdition(a.optLong("id").toString(), a.optString("title"), a.optJSONObject("artist")?.optString("name").orEmpty(),
            a.optString("cover_big"), trackCount = a.optInt("nb_tracks", 0).coerceAtLeast(0),
            recordType = a.optString("record_type").takeIf { it.length in 1..20 }.orEmpty(),
            explicit = a.optBoolean("explicit_lyrics", false))
            .takeIf { it.title.isNotBlank() && it.artist.isNotBlank() }
    }

    /** "Artist Title" for a pasted Deezer song link, to search the lossless sources by; null when Deezer has none. */
    suspend fun songName(deezerTrackId: String): String? = withContext(Dispatchers.IO) {
        if (!deezerTrackId.matches(DIGITS_ONLY)) return@withContext null
        val t = runCatching { get("https://api.deezer.com/track/$deezerTrackId") }.getOrNull() ?: return@withContext null
        val title = t.optString("title").trim()
        val artist = t.optJSONObject("artist")?.optString("name").orEmpty().trim()
        if (title.isBlank() || artist.isBlank()) null else "$artist $title"
    }

    suspend fun load(shflId: String, edition: AlbumEdition): AlbumJourney = withContext(Dispatchers.IO) {
        require(edition.id.matches(DIGITS_ONLY))
        val album = get("https://api.deezer.com/album/${edition.id}")
        check(album.getString("title") == edition.title) { "Album metadata changed. Search again." }
        check(AlbumTrackMatcher.key(album.getJSONObject("artist").getString("name")) == AlbumTrackMatcher.key(edition.artist)) {
            "The album artist changed. Search again."
        }
        val total = album.getInt("nb_tracks")
        check(total in 1..250) { "This edition has an unsupported track count." }
        val rows = mutableListOf<AlbumJourneyTrack>()
        var page = get("https://api.deezer.com/album/${edition.id}/tracks?limit=100")
        val visited = mutableSetOf<String>()
        while (true) {
            val tracks = page.getJSONArray("data")
            for (i in 0 until tracks.length()) {
                val t = tracks.getJSONObject(i)
                val title = t.getString("title") // Preserve live/remix/version suffixes.
                val duration = t.getLong("duration") * 1_000
                check(title.isNotBlank() && duration > 0) { "The album has incomplete track metadata." }
                rows += AlbumJourneyTrack(t.getLong("id").toString(), title,
                    t.getJSONObject("artist").getString("name"), duration,
                    t.optInt("disk_number", 1).coerceAtLeast(1), t.optInt("track_position", rows.size + 1))
            }
            val next = page.optString("next")
            if (next.isBlank() || next == "null") break
            val url = URL(next.replaceFirst("http://api.deezer.com/", "https://api.deezer.com/"))
            check(url.protocol == "https" && url.host == "api.deezer.com" && url.userInfo == null && url.port == -1 &&
                url.path == "/album/${edition.id}/tracks" && visited.add(url.toString()) && visited.size <= 10) {
                "Invalid album pagination response."
            }
            page = get(url.toString())
        }
        check(rows.size == total && rows.map { it.id }.distinct().size == total) { "The complete album tracklist is unavailable. Retry later." }
        // The largest cover Deezer has (1000 px), for the tags and the album sheet; the search's 500 px otherwise.
        val cover = album.optString("cover_xl").takeIf { it.startsWith("https://") } ?: edition.cover
        val released = album.optString("release_date").takeIf { it.matches(RELEASE_DATE_PATTERN) }.orEmpty()
        AlbumJourney(shflId, edition.title, edition.artist, cover, edition.id,
            rows.sortedWith(compareBy<AlbumJourneyTrack> { it.disc }.thenBy { it.number }),
            releaseDate = released)
    }

    private fun get(url: String): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 20_000; instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Harmony/1.0 AlbumMetadata")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Album metadata unavailable (HTTP $code). Try again later.")
            val bytes = connection.inputStream.use { it.readBytesLimited(2_000_000) }
            val data = JSONObject(String(bytes, Charsets.UTF_8))
            check(!data.has("error")) { "The metadata provider could not return this album. Try another edition." }
            return data
        } finally { connection.disconnect() }
    }
    private fun java.io.InputStream.readBytesLimited(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8_192)
        while (true) {
            val count = read(buffer)
            if (count == -1) break
            check(out.size() + count <= limit) { "Album metadata response is too large." }
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }
}
