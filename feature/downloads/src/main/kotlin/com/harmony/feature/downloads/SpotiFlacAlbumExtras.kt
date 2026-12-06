package com.harmony.feature.downloads

import java.util.Locale

/**
 * What the runtime found out about an album (genre, label, copyright) while
 * downloading one of its songs, kept so its other songs can send it along.
 *
 * The runtime looks these up for every song it downloads (Deezer by ISRC, then
 * MusicBrainz for a genre, at most one request a second) unless the request
 * already carries them. They belong to the album, so once one song has them the
 * rest of the album needs no lookup.
 */
internal class SpotiFlacAlbumExtras(private val kept: Int = 32) {
    data class Extras(val genre: String = "", val label: String = "", val copyright: String = "") {
        val isEmpty: Boolean get() = genre.isBlank() && label.isBlank() && copyright.isBlank()
    }

    private val known = object : LinkedHashMap<String, Extras>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Extras>?) = size > kept
    }

    /** What is known about [album] by [albumArtist]; null when nothing is yet. */
    @Synchronized
    fun known(album: String, albumArtist: String): Extras? = key(album, albumArtist)?.let(known::get)

    /** Keeps what a song of [album] came back with; what it left blank stays as it was. */
    @Synchronized
    fun remember(album: String, albumArtist: String, genre: String, label: String, copyright: String) {
        val key = key(album, albumArtist) ?: return
        val before = known[key] ?: Extras()
        val after = Extras(
            genre = genre.trim().ifBlank { before.genre },
            label = label.trim().ifBlank { before.label },
            copyright = copyright.trim().ifBlank { before.copyright },
        )
        if (!after.isEmpty) known[key] = after
    }

    private fun key(album: String, albumArtist: String): String? {
        val name = album.trim().lowercase(Locale.ROOT)
        if (name.isEmpty()) return null
        return name + '\u0000' + albumArtist.trim().lowercase(Locale.ROOT)
    }
}

/**
 * The tags the runtime embeds besides the song's identity, from its answer:
 * Harmony writes them itself now that the runtime hands the file over as it
 * came (embed_metadata off). Same names and values as the runtime's own
 * (download_metadata_fields).
 */
internal object SpotiFlacResponseTags {
    fun extra(text: (String) -> String, explicit: Boolean): Map<String, String> = buildMap {
        for ((tag, field) in listOf(
            "GENRE" to "genre",
            "ORGANIZATION" to "label",
            "COPYRIGHT" to "copyright",
            "COMPOSER" to "composer",
            "COMMENT" to "comment",
            "BARCODE" to "upc",
        )) {
            val value = text(field).trim()
            if (value.isNotEmpty() && value != "null") put(tag, value)
        }
        if (explicit) put("ITUNESADVISORY", "1")
        val albumType = text("album_type").trim().takeIf { it.isNotEmpty() && it != "null" }
        if (albumType != null) {
            put("RELEASETYPE", albumType.lowercase(Locale.ROOT))
            if (albumType.equals("compilation", ignoreCase = true)) put("COMPILATION", "1")
        }
    }
}
