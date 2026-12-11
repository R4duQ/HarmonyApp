package com.harmony.desktop.online

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** An artist as Wikipedia and MusicBrainz tell it. */
data class ArtistInfo(
    val about: String? = null,
    val aboutMore: String? = null,
    val imageUrl: String? = null,
    val thumbnailUrl: String? = null,
    val wikiUrl: String? = null,
    val born: String? = null,
    val area: String? = null,
    val aliases: List<String> = emptyList(),
    val memberOf: List<String> = emptyList(),
    val labels: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val activeSince: String? = null,
)

/** One person's part on a release ("Mike Dean · Producer, co-producer"), with the tracks. */
data class Credit(val name: String, val roles: List<String>, val tracks: List<Int>)

/** A release as MusicBrainz has it, and its Wikipedia story. */
data class ReleaseInfo(
    val about: String? = null,
    val wikiUrl: String? = null,
    val date: String? = null,
    val labels: List<String> = emptyList(),
    val mbid: String? = null,
    val performers: List<Credit> = emptyList(),
    val production: List<Credit> = emptyList(),
    val writers: List<Credit> = emptyList(),
    val otherReleases: List<Pair<String, String>> = emptyList(),
)

/** A song's words, line by line with their times when synced. */
data class Lyrics(val lines: List<Pair<Long?, String>>, val synced: Boolean)

/**
 * Artist stories, credits and lyrics from free sources: Wikipedia, MusicBrainz
 * and LRCLIB. Answers are kept in [dir] so each is asked once; nothing personal
 * is sent, only the names being looked up.
 */
class OnlineInfo(private val dir: File, private val enabled: () -> Boolean = { true }) {
    private data class CachedEntry<T>(val value: T)

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build()
    private val mbLock = Mutex()
    private var lastMb = 0L
    private val wikiPermits = Semaphore(4)
    private val artistCache = ConcurrentHashMap<String, CachedEntry<ArtistInfo?>>()
    private val artistImageCache = ConcurrentHashMap<String, CachedEntry<String?>>()

    private fun key(s: String) = MessageDigest.getInstance("SHA-1")
        .digest(s.lowercase(Locale.ROOT).toByteArray())
        .joinToString("") { "%02x".format(Locale.ROOT, it) }

    fun cachedArtist(name: String): ArtistInfo? = artistCache[key(name)]?.value

    fun cachedArtistImage(name: String): String? {
        val k = key(name)
        artistImageCache[k]?.let { return it.value }
        return artistCache[k]?.value?.let { it.thumbnailUrl ?: it.imageUrl }
    }

    private fun writeCacheFile(f: File, json: JSONObject) = runCatching {
        dir.mkdirs()
        val tmp = File(dir, "${f.name}.${UUID.randomUUID()}.tmp")
        try {
            tmp.writeText(json.toString())
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private suspend fun cached(kind: String, id: String, fetch: suspend () -> JSONObject?): JSONObject? = withContext(Dispatchers.IO) {
        val f = File(dir, "$kind-${key(id)}.json")
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 30L * 24 * 3600 * 1000) {
            val cached = runCatching { JSONObject(f.readText()) }.getOrNull()
            if (cached != null && cached.length() > 0) return@withContext cached
        }
        // Lookups off: only what was saved before.
        if (!enabled()) return@withContext if (f.exists()) runCatching { JSONObject(f.readText()) }.getOrNull()?.takeIf { it.length() > 0 } else null
        val got = try {
            fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (got != null && got.length() > 0) runCatching {
            dir.mkdirs()
            val tmp = File(dir, "${f.name}.${UUID.randomUUID()}.tmp")
            try {
                tmp.writeText(got.toString())
                try {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: Exception) {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
        got
    }

    private fun get(url: String): String? {
        val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(12))
            .header("User-Agent", "Harmony/1.0 (music player for Windows)")
            .header("Accept", "application/json").GET().build()
        val res = http.send(req, HttpResponse.BodyHandlers.ofString())
        return if (res.statusCode() == 200) res.body() else null
    }

    /** MusicBrainz asks for one request a second. */
    private suspend fun mb(path: String): JSONObject? {
        mbLock.withLock {
            val now = System.nanoTime()
            if (lastMb != 0L) {
                val wait = 1100L - (now - lastMb) / 1_000_000L
                if (wait > 0) kotlinx.coroutines.delay(wait)
            }
            lastMb = System.nanoTime()
        }
        return get("https://musicbrainz.org/ws/2/$path")?.let { JSONObject(it) }
    }

    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)

    private fun wiki(title: String): JSONObject? =
        get("https://en.wikipedia.org/api/rest_v1/page/summary/" + enc(title.replace(' ', '_')).replace("+", "_"))?.let { JSONObject(it) }
            ?.takeIf { it.optString("type") != "disambiguation" }

    private fun wikiArtist(name: String): JSONObject? =
        wiki("$name (musician)") ?: wiki("$name (rapper)") ?: wiki("$name (band)") ?: wiki(name)?.takeIf {
            val d = it.optString("description").lowercase(Locale.ROOT)
            listOf("singer", "rapper", "band", "musician", "producer", "duo", "group", "dj", "composer", "songwriter").any { k -> k in d }
        }

    /** Fast Wikipedia-only lookup for artist avatar thumbnails without waiting on MusicBrainz rate limits. */
    suspend fun artistImage(name: String): String? {
        val k = key(name)
        artistImageCache[k]?.let { return it.value }
        artistCache[k]?.value?.let { info ->
            val img = info.thumbnailUrl ?: info.imageUrl
            artistImageCache[k] = CachedEntry(img)
            return img
        }
        return withContext(Dispatchers.IO) {
            val fullFile = File(dir, "artist-$k.json")
            if (fullFile.exists() && System.currentTimeMillis() - fullFile.lastModified() < 30L * 24 * 3600 * 1000) {
                val cached = runCatching { JSONObject(fullFile.readText()) }.getOrNull()
                if (cached != null && cached.length() > 0) {
                    val img = cached.optString("thumb").ifBlank { cached.optString("image").ifBlank { null } }
                    artistImageCache[k] = CachedEntry(img)
                    return@withContext img
                }
            }
            val imgFile = File(dir, "artistimg-$k.json")
            if (imgFile.exists()) {
                val obj = runCatching { JSONObject(imgFile.readText()) }.getOrNull()
                val ageMs = System.currentTimeMillis() - imgFile.lastModified()
                val hit = obj?.optString("image")?.takeIf { it.isNotBlank() }
                if (hit != null && ageMs < 30L * 24 * 3600 * 1000) {
                    artistImageCache[k] = CachedEntry(hit)
                    return@withContext hit
                }
                if (obj != null && obj.optBoolean("empty", false) && ageMs < 7L * 24 * 3600 * 1000) {
                    artistImageCache[k] = CachedEntry(null)
                    return@withContext null
                }
            }
            if (!enabled()) return@withContext null
            val img = try {
                wikiPermits.withPermit {
                    val w = wikiArtist(name)
                    w?.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.isNotBlank() }
                        ?: w?.optJSONObject("originalimage")?.optString("source")?.takeIf { it.isNotBlank() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline or Wikipedia down: not an answer, so nothing is saved and the next look tries again.
                return@withContext null
            }
            val toSave = if (img != null) JSONObject().put("image", img) else JSONObject().put("empty", true)
            writeCacheFile(imgFile, toSave)
            artistImageCache[k] = CachedEntry(img)
            img
        }
    }

    suspend fun artist(name: String): ArtistInfo? {
        val k = key(name)
        artistCache[k]?.let { return it.value }
        val info = cached("artist", name) {
            val o = JSONObject()
            val w = wikiArtist(name)
            if (w != null) {
                w.optString("extract").takeIf { it.isNotBlank() }?.let { o.put("extract", it) }
                w.optJSONObject("originalimage")?.optString("source")?.takeIf { it.isNotBlank() }?.let { o.put("image", it) }
                w.optJSONObject("thumbnail")?.optString("source")?.takeIf { it.isNotBlank() }?.let { o.put("thumb", it) }
                w.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page")?.takeIf { it.isNotBlank() }?.let { o.put("url", it) }
            }
            val search = mb("artist?query=" + enc("artist:\"$name\"") + "&limit=1&fmt=json")
            val hit = search?.optJSONArray("artists")?.optJSONObject(0)?.takeIf { it.optInt("score") >= 90 }
            if (hit != null) {
                val full = mb("artist/${hit.getString("id")}?inc=aliases+artist-rels+label-rels+genres&fmt=json")
                if (full != null) o.put("mb", full)
            }
            o.takeIf { it.length() > 0 }
        }?.let { o ->
            val mb = o.optJSONObject("mb")
            val extract = o.optString("extract").takeIf { it.isNotBlank() }
            val split = extract?.split(Regex("(?<=\\.)\\s+"))
            val life = mb?.optJSONObject("life-span")
            val rels = mb?.optJSONArray("relations") ?: JSONArray()
            val members = (0 until rels.length()).map { rels.getJSONObject(it) }
                .filter { it.optString("type") == "member of band" && it.optString("direction") == "forward" }
                .mapNotNull { it.optJSONObject("artist")?.optString("name") }.distinct()
            val labels = (0 until rels.length()).map { rels.getJSONObject(it) }
                .mapNotNull { it.optJSONObject("label")?.optString("name") }.distinct()
            val aliases = mb?.optJSONArray("aliases")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("name") } }?.filter { it.isNotBlank() && it != mb.optString("name") }?.distinct()?.take(3) ?: emptyList()
            val genres = mb?.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.sortedByDescending { it.optInt("count") }.map { it.optString("name") } } ?: emptyList()
            ArtistInfo(
                about = split?.take(3)?.joinToString(" "),
                aboutMore = split?.drop(3)?.joinToString(" ")?.ifBlank { null },
                imageUrl = o.optString("image").ifBlank { null },
                thumbnailUrl = o.optString("thumb").ifBlank { null },
                wikiUrl = o.optString("url").ifBlank { null },
                born = listOfNotNull(life?.optString("begin")?.ifBlank { null }, mb?.optJSONObject("begin-area")?.optString("name")).joinToString(", ").ifBlank { null },
                area = mb?.optJSONObject("begin-area")?.optString("name") ?: mb?.optJSONObject("area")?.optString("name"),
                aliases = aliases,
                memberOf = members,
                labels = labels.take(4),
                genres = genres.take(6),
                activeSince = life?.optString("begin")?.take(4),
            )
        }
        // Only a found artist is kept for the session; nothing found (or offline) is asked again next time.
        if (info != null) {
            artistCache[k] = CachedEntry(info)
            artistImageCache[k] = CachedEntry(info.thumbnailUrl ?: info.imageUrl)
        }
        return info
    }

    suspend fun release(artist: String, album: String): ReleaseInfo? = cached("release", "$artist\u0000$album") {
        val o = JSONObject()
        val w = wiki("$album ($artist album)") ?: wiki("$album (album)") ?: wiki(album)?.takeIf {
            val d = it.optString("description").lowercase(Locale.ROOT)
            "album" in d || "mixtape" in d
        }
        if (w != null) {
            w.optString("extract").takeIf { it.isNotBlank() }?.let { o.put("extract", it) }
            w.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page")?.takeIf { it.isNotBlank() }?.let { o.put("url", it) }
        }
        val search = mb("release?query=" + enc("release:\"$album\" AND artist:\"$artist\"") + "&limit=8&fmt=json")
        val releases = search?.optJSONArray("releases")
        val best = releases?.optJSONObject(0)?.takeIf { it.optInt("score") >= 85 }
        if (best != null) {
            mb("release/${best.getString("id")}?inc=recordings+artist-credits+labels+recording-level-rels+work-level-rels+artist-rels+release-groups&fmt=json")?.let { o.put("mb", it) }
            val others = JSONArray()
            for (i in 1 until releases.length()) {
                val r = releases.getJSONObject(i)
                if (r.optInt("score") < 85) continue
                val fmt = r.optJSONArray("media")?.optJSONObject(0)?.optString("format") ?: "Release"
                others.put(JSONObject().put("format", fmt).put("detail", listOfNotNull(r.optString("date").take(4).ifBlank { null }, r.optString("country").ifBlank { null }).joinToString(" · ")))
            }
            if (others.length() > 0) o.put("others", others)
        }
        o.takeIf { it.length() > 0 }
    }?.let { o ->
        val mb = o.optJSONObject("mb")
        val performers = LinkedHashMap<String, Pair<MutableSet<String>, MutableSet<Int>>>()
        val production = LinkedHashMap<String, Pair<MutableSet<String>, MutableSet<Int>>>()
        val writers = LinkedHashMap<String, Pair<MutableSet<String>, MutableSet<Int>>>()
        fun add(map: MutableMap<String, Pair<MutableSet<String>, MutableSet<Int>>>, name: String, role: String, track: Int) {
            val e = map.getOrPut(name) { mutableSetOf<String>() to mutableSetOf() }
            e.first += role; e.second += track
        }
        val media = mb?.optJSONArray("media") ?: JSONArray()
        var n = 0
        for (m in 0 until media.length()) {
            val tracks = media.getJSONObject(m).optJSONArray("tracks") ?: continue
            for (t in 0 until tracks.length()) {
                n++
                val rec = tracks.getJSONObject(t).optJSONObject("recording") ?: continue
                val credit = rec.optJSONArray("artist-credit") ?: JSONArray()
                for (c in 0 until credit.length()) {
                    val name = credit.getJSONObject(c).optJSONObject("artist")?.optString("name") ?: continue
                    add(performers, name, if (c == 0) "Vocals" else "Guest vocals", n)
                }
                val rels = rec.optJSONArray("relations") ?: JSONArray()
                for (r in 0 until rels.length()) {
                    val rel = rels.getJSONObject(r)
                    val name = rel.optJSONObject("artist")?.optString("name")
                    val type = rel.optString("type")
                    if (name != null) {
                        when (type) {
                            "producer", "co-producer", "mix", "engineer", "programming", "recording", "mastering" -> add(production, name, type.replaceFirstChar { it.uppercase(Locale.ROOT) }, n)
                            "vocal", "instrument", "performer" -> add(performers, name, type.replaceFirstChar { it.uppercase(Locale.ROOT) }, n)
                        }
                    }
                    val work = rel.optJSONObject("work")
                    val wr = work?.optJSONArray("relations") ?: continue
                    for (k in 0 until wr.length()) {
                        val x = wr.getJSONObject(k)
                        val who = x.optJSONObject("artist")?.optString("name") ?: continue
                        if (x.optString("type") in setOf("writer", "composer", "lyricist")) add(writers, who, x.optString("type").replaceFirstChar { it.uppercase(Locale.ROOT) }, n)
                    }
                }
            }
        }
        fun list(map: Map<String, Pair<MutableSet<String>, MutableSet<Int>>>) =
            map.map { (k, v) -> Credit(k, v.first.toList(), v.second.sorted()) }.sortedByDescending { it.tracks.size }
        val labels = mb?.optJSONArray("label-info")?.let { a -> (0 until a.length()).mapNotNull { a.getJSONObject(it).optJSONObject("label")?.optString("name") } }?.distinct() ?: emptyList()
        val others = o.optJSONArray("others")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { r -> r.optString("format") to r.optString("detail") } } } ?: emptyList()
        ReleaseInfo(
            about = o.optString("extract").ifBlank { null },
            wikiUrl = o.optString("url").ifBlank { null },
            date = mb?.optString("date")?.ifBlank { null },
            labels = labels,
            mbid = mb?.optString("id")?.ifBlank { null },
            performers = list(performers),
            production = list(production),
            writers = list(writers),
            otherReleases = others,
        )
    }

    suspend fun genre(name: String): String? = cached("genre", name) {
        val w = wiki("$name music") ?: wiki(name)
        w?.let { JSONObject().put("extract", it.optString("extract")) }
    }?.optString("extract")?.ifBlank { null }

    suspend fun lyrics(artist: String, title: String, album: String, durationS: Long): Lyrics? = cached("lyrics", "$artist\u0000$title") {
        val url = "https://lrclib.net/api/get?artist_name=${enc(artist)}&track_name=${enc(title)}&album_name=${enc(album)}&duration=$durationS"
        get(url)?.let { JSONObject(it) } ?: get("https://lrclib.net/api/search?artist_name=${enc(artist)}&track_name=${enc(title)}")?.let { JSONArray(it).optJSONObject(0) }
    }?.let { o ->
        val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
        if (synced != null) {
            val re = Regex("""\[(\d+):(\d+)(?:\.(\d+))?]\s*(.*)""")
            val lines = synced.lines().mapNotNull { l ->
                re.matchEntire(l.trim())?.destructured?.let { (m, s, cs, text) ->
                    val frac = cs.padEnd(3, '0').take(3).toLongOrNull() ?: 0
                    (m.toLong() * 60_000 + s.toLong() * 1000 + frac) to text
                }
            }
            Lyrics(lines, synced = true)
        } else {
            o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }?.let { p -> Lyrics(p.lines().map { null to it }, synced = false) }
        }
    }
}
