package com.harmony.data.library.m3u

import com.harmony.core.model.Song
import java.util.Locale

/**
 * Minimal Extended-M3U reader/writer. Pure Kotlin, fully unit-testable.
 *
 * Export writes #EXTM3U with #EXTINF lines (duration + "Artist - Title") and
 * the song's URI. Other players on the same device can open content URIs;
 * for portability to desktop players the settings UI (Phase 8) will offer
 * a "use file paths" toggle once SAF paths are resolvable.
 *
 * Import is lenient by necessity: playlists in the wild contain absolute
 * paths from other devices, Windows separators, and stray blank lines.
 * We normalise separators and match on decreasing path-suffix specificity —
 * the same strategy foobar2000/Poweramp use, because it's the only thing
 * that works across path schemes.
 */
object M3uCodec {

    private val PERCENT_ENCODED_REGEX = Regex("(?:%[0-9a-fA-F]{2})+")

    fun export(songs: List<Song>): String = buildString {
        appendLine("#EXTM3U")
        songs.forEach { song ->
            appendLine("#EXTINF:${song.durationMs / 1000},${song.artist} - ${song.title}")
            appendLine(song.uri)
        }
    }

    /** @return library song ids in playlist order for entries that matched. */
    fun matchImport(m3uContent: String, library: List<Song>): List<Long> {
        val entries = m3uContent.removePrefix("\uFEFF").lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { it.replace('\\', '/') }
            .toList()
        if (entries.isEmpty() || library.isEmpty()) return emptyList()

        // Pre-index library by exact URI, normalised path, and 1/2/3-segment lowercase suffixes
        // so import matching runs in O(N + M) instead of O(M * N).
        val byExactUri = HashMap<String, Long>(library.size)
        val byNormalisedPath = HashMap<String, Long>(library.size)
        val suffixMaps = Array(3) { HashMap<String, Long?>(library.size) }

        for (song in library) {
            if (song.uri !in byExactUri) byExactUri[song.uri] = song.id
            val path = normalise(song.uri)
            if (path !in byNormalisedPath) byNormalisedPath[path] = song.id
            val lowerPath = path.lowercase(Locale.ROOT)
            var slashIndex = lowerPath.length
            for (depth in 0 until 3) {
                slashIndex = lowerPath.lastIndexOf('/', slashIndex - 1)
                if (slashIndex < 0) break
                val suffix = lowerPath.substring(slashIndex)
                val map = suffixMaps[depth]
                if (suffix in map) {
                    map[suffix] = null // Ambiguous suffix shared by multiple library songs.
                } else {
                    map[suffix] = song.id
                }
                if (slashIndex == 0) break
            }
        }

        return entries.mapNotNull { entry ->
            // Preserve content-provider authority and literal '+' in exact URI matches.
            byExactUri[entry]?.let { return@mapNotNull it }
            val target = normalise(entry)
            // Exact normalised path match first, then longest unambiguous suffix match.
            byNormalisedPath[target] ?: bestSuffixMatch(target, suffixMaps)
        }
    }

    private fun bestSuffixMatch(target: String, suffixMaps: Array<HashMap<String, Long?>>): Long? {
        val targetSegments = target.lowercase(Locale.ROOT).split('/').filter { it.isNotEmpty() }
        // Try matching the last 3, then 2, then 1 path segments.
        for (depth in minOf(3, targetSegments.size) downTo 1) {
            val suffix = "/" + targetSegments.takeLast(depth).joinToString("/")
            val match = suffixMaps[depth - 1][suffix]
            if (match != null) return match
            // A basename shared by two albums is ambiguous (stored as null); never import an arbitrary song.
        }
        return null
    }

    private fun normalise(uriOrPath: String): String {
        // URLDecoder is a form decoder: preserve '+', and only decode complete
        // percent-encoded runs so literal filenames such as "100% Love.flac" are valid.
        val decoded = PERCENT_ENCODED_REGEX.replace(uriOrPath) { match ->
            java.net.URLDecoder.decode(match.value, "UTF-8")
        }
        return "/" + decoded.replace('\\', '/').substringAfter("://").trimStart('/')
    }
}
