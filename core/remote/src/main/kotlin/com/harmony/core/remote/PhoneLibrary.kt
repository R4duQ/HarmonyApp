package com.harmony.core.remote

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/** One song of the phone's library, as a linked computer lists it. */
data class LibrarySong(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String?,
    val albumId: Long,
    val durationMs: Long,
    val track: Int?,
    val disc: Int?,
    val year: Int?,
    /** Whether [PhoneLibrary.artUrl] has a cover for it. */
    val hasArt: Boolean,
    /** "FLAC 16/44.1", "MP3 320"; null when unknown. */
    val quality: String?,
)

/**
 * The phone's library as a linked computer lists it ([PhoneLinkPaths]).
 * Sent compactly (a row of values per song), since a library can hold tens
 * of thousands; [version] changes whenever anything in it does.
 */
data class PhoneLibrary(val version: String, val songs: List<LibrarySong>) {
    fun toJson(): String {
        val rows = JSONArray()
        songs.forEach { s ->
            rows.put(
                JSONArray()
                    .put(s.id).put(s.title).put(s.artist).put(s.album).put(s.albumArtist ?: JSONObject.NULL).put(s.albumId)
                    .put(s.durationMs).put(s.track ?: JSONObject.NULL).put(s.disc ?: JSONObject.NULL).put(s.year ?: JSONObject.NULL)
                    .put(if (s.hasArt) 1 else 0).put(s.quality ?: JSONObject.NULL),
            )
        }
        return JSONObject().put("v", version).put("format", FORMAT).put("songs", rows).toString()
    }

    companion object {
        /** The order of the values in each row. */
        const val FORMAT = "id,title,artist,album,albumArtist,albumId,durationMs,track,disc,year,art,quality"

        fun fromJson(json: String): PhoneLibrary? = runCatching {
            val o = JSONObject(json)
            val rows = o.getJSONArray("songs")
            fun JSONArray.str(i: Int): String? = if (isNull(i)) null else optString(i)
            fun JSONArray.int(i: Int): Int? = if (isNull(i)) null else optInt(i)
            PhoneLibrary(
                o.getString("v"),
                List(rows.length()) { i ->
                    val r = rows.getJSONArray(i)
                    LibrarySong(
                        id = r.getLong(0), title = r.optString(1), artist = r.optString(2), album = r.optString(3),
                        albumArtist = r.str(4), albumId = r.optLong(5), durationMs = r.optLong(6),
                        track = r.int(7), disc = r.int(8), year = r.int(9), hasArt = r.optInt(10) == 1, quality = r.str(11),
                    )
                },
            )
        }.getOrNull()

        /**
         * A version for [songs]: the same for the same library, another one
         * after any change that shows (a song added, removed, re-tagged).
         */
        fun versionOf(songs: List<LibrarySong>): String {
            var h = 1125899906842597L
            songs.forEach { s ->
                h = 31 * h + s.id
                h = 31 * h + s.title.hashCode()
                h = 31 * h + s.artist.hashCode()
                h = 31 * h + s.album.hashCode()
                h = 31 * h + s.durationMs
                h = 31 * h + (if (s.hasArt) 1 else 0)
            }
            return songs.size.toString(16) + "-" + java.lang.Long.toHexString(h)
        }
    }
}

/**
 * Where a linked computer gets the phone's library: [url] serves it
 * ([PhoneLibrary] as JSON), [artUrl] a song's cover, and [version] says
 * whether the copy it has is still the phone's.
 */
data class LibraryOffer(val version: String, val url: String, val artBase: String) {
    /** The cover of song [id]. */
    fun artUrl(id: Long): String = artBase.replace(ID_PLACEHOLDER, id.toString())

    fun toJsonObject(): JSONObject = JSONObject().put("version", version).put("url", url).put("art", artBase)

    companion object {
        const val ID_PLACEHOLDER = "{id}"

        fun fromJson(o: JSONObject): LibraryOffer? = runCatching {
            LibraryOffer(o.getString("version"), o.getString("url"), o.getString("art"))
        }.getOrNull()
    }
}

/** Fetches a phone's library from its [LibraryOffer.url]: one plain HTTP GET (the phone serves it on the home network). */
object LibraryFetch {
    fun get(url: String, timeoutMs: Int = 8_000, maxBytes: Int = 64 shl 20): PhoneLibrary {
        val u = URI(url)
        val host = u.host ?: throw IOException("no host in $url")
        val port = if (u.port > 0) u.port else 80
        val path = (u.rawPath ?: "/") + (u.rawQuery?.let { "?$it" } ?: "")
        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            val out = socket.getOutputStream()
            out.write("GET $path HTTP/1.1\r\nHost: $host:$port\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
            out.flush()
            val input = java.io.BufferedInputStream(socket.getInputStream())
            val status = line(input) ?: throw IOException("no answer")
            val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("bad answer: $status")
            var length = -1
            while (true) {
                val h = line(input) ?: break
                if (h.isEmpty()) break
                val colon = h.indexOf(':')
                if (colon > 0 && h.substring(0, colon).trim().equals("content-length", true)) length = h.substring(colon + 1).trim().toIntOrNull() ?: -1
            }
            if (code != 200) throw IOException("HTTP $code")
            if (length > maxBytes) throw IOException("library too large ($length bytes)")
            val body = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                body.write(buf, 0, n)
                if (body.size() > maxBytes) throw IOException("library too large")
            }
            return PhoneLibrary.fromJson(body.toString(Charsets.UTF_8.name())) ?: throw IOException("unreadable library")
        }
    }

    private fun line(input: java.io.InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString()
            if (b != '\r'.code) sb.append(b.toChar())
        }
    }
}
