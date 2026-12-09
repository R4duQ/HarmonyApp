package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.SpotifyPlaylistClient
import java.util.Locale

/**
 * A link someone pasted into Add's search (11-download-rules.md R5).
 *
 * Recognised by shape alone, with no network: the Add tab shows the matching
 * card as soon as the text arrives. What a link can do (get a song, an album,
 * import a playlist, convert a video) is decided by the card, not here.
 */
sealed interface MusicLink {
    /** The link as found in the text, without the words around it. */
    val url: String

    data class YouTube(override val url: String) : MusicLink

    data class SpotifyTrack(override val url: String, val id: String) : MusicLink
    data class SpotifyAlbum(override val url: String, val id: String) : MusicLink
    data class SpotifyPlaylist(override val url: String, val id: String) : MusicLink

    data class DeezerTrack(override val url: String, val id: String) : MusicLink
    data class DeezerAlbum(override val url: String, val id: String) : MusicLink
    data class DeezerPlaylist(override val url: String, val id: String) : MusicLink

    data class TidalTrack(override val url: String, val id: String) : MusicLink
    data class TidalAlbum(override val url: String, val id: String) : MusicLink

    /** A file on a server, ending in .flac. */
    data class DirectFlac(override val url: String) : MusicLink

    /** A web link Harmony cannot get music from. */
    data class Other(override val url: String) : MusicLink
}

object MusicLinks {
    /**
     * The first link in [text], or null when there is none (the text is a
     * search). Shared text often wraps the link in words ("Listen to … on
     * Spotify: https://…"), so the link is found anywhere in it.
     */
    fun parse(text: String): MusicLink? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        // Spotify's own URIs (spotify:track:…) are not web links.
        SPOTIFY_URI.find(trimmed)?.let { match ->
            val (kind, id) = match.destructured
            return spotify(kind.lowercase(Locale.ROOT), match.value, id)
        }
        val url = WEB_LINK.find(trimmed)?.value?.trimEnd(*TRAILING) ?: return null
        // By hand rather than java.net.URI, which refuses links with a stray
        // character that every browser opens.
        val parts = URL_PARTS.matchEntire(url) ?: return MusicLink.Other(url)
        val host = parts.groupValues[1].substringAfterLast('@').substringBefore(':')
            .lowercase(Locale.ROOT).removePrefix("www.").removePrefix("m.")
        val segments = parts.groupValues[2].split('/').filter { it.isNotEmpty() }
        return when {
            isYouTubeHost(host) -> MusicLink.YouTube(url)
            host == "open.spotify.com" || host == "play.spotify.com" -> spotifyPath(url, segments)
            host == "deezer.com" -> deezerPath(url, segments)
            host == "tidal.com" || host == "listen.tidal.com" -> tidalPath(url, segments)
            segments.lastOrNull()?.lowercase(Locale.ROOT)?.endsWith(".flac") == true -> MusicLink.DirectFlac(url)
            else -> MusicLink.Other(url)
        }
    }

    /** The same hosts the converter accepts (MusicDownloadRepository.isYouTubeUrl). */
    fun isYouTubeHost(host: String): Boolean =
        host == "youtu.be" || host.endsWith("youtube.com") || host.endsWith("youtube-nocookie.com")

    private fun spotifyPath(url: String, segments: List<String>): MusicLink {
        // open.spotify.com/intl-ro/track/<id>
        val path = if (segments.firstOrNull()?.startsWith("intl-") == true) segments.drop(1) else segments
        val kind = path.getOrNull(0)?.lowercase(Locale.ROOT)
        val id = path.getOrNull(1)?.takeIf { SPOTIFY_ID.matches(it) } ?: return MusicLink.Other(url)
        return spotify(kind.orEmpty(), url, id)
    }

    private fun spotify(kind: String, url: String, id: String): MusicLink = when (kind) {
        "track" -> MusicLink.SpotifyTrack(url, id)
        "album" -> MusicLink.SpotifyAlbum(url, id)
        // The playlist import reads its own link shape; agree with it.
        "playlist" -> SpotifyPlaylistClient.extractPlaylistId(url)
            ?.let { MusicLink.SpotifyPlaylist(url, it) }
            ?: MusicLink.SpotifyPlaylist(url, id)
        else -> MusicLink.Other(url)
    }

    private fun deezerPath(url: String, segments: List<String>): MusicLink {
        // deezer.com/ro/track/<id> or deezer.com/track/<id>
        val path = if (segments.firstOrNull()?.length == 2) segments.drop(1) else segments
        val id = path.getOrNull(1)?.takeIf { NUMERIC_ID.matches(it) } ?: return MusicLink.Other(url)
        return when (path.getOrNull(0)?.lowercase(Locale.ROOT)) {
            "track" -> MusicLink.DeezerTrack(url, id)
            "album" -> MusicLink.DeezerAlbum(url, id)
            "playlist" -> MusicLink.DeezerPlaylist(url, id)
            else -> MusicLink.Other(url)
        }
    }

    private fun tidalPath(url: String, segments: List<String>): MusicLink {
        // tidal.com/browse/track/<id>, tidal.com/track/<id>, listen.tidal.com/album/<id>
        val path = if (segments.firstOrNull()?.lowercase(Locale.ROOT) == "browse") segments.drop(1) else segments
        val id = path.getOrNull(1)?.takeIf { NUMERIC_ID.matches(it) } ?: return MusicLink.Other(url)
        return when (path.getOrNull(0)?.lowercase(Locale.ROOT)) {
            "track" -> MusicLink.TidalTrack(url, id)
            "album" -> MusicLink.TidalAlbum(url, id)
            else -> MusicLink.Other(url)
        }
    }

    private val WEB_LINK = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE)
    private val URL_PARTS = Regex("https?://([^/?#]+)([^?#]*).*", RegexOption.IGNORE_CASE)
    private val SPOTIFY_URI = Regex("spotify:(track|album|playlist):([A-Za-z0-9]{10,64})", RegexOption.IGNORE_CASE)
    private val SPOTIFY_ID = Regex("[A-Za-z0-9]{10,64}")
    private val NUMERIC_ID = Regex("[0-9]{1,20}")

    /** Punctuation that ends a sentence, not a link. */
    private val TRAILING = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '\'')
}
