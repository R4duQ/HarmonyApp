package com.harmony.desktop.ui

import com.harmony.desktop.PlayStat
import com.harmony.desktop.library.LocalTrack

/** An album in the library, as the Rich screens show it. */
data class AlbumEntry(
    val title: String,
    val artist: String,
    val tracks: List<LocalTrack>,
    val year: Int?,
    val genre: String?,
    val added: Long,
    val plays: Int,
    val lastPlayed: Long,
) {
    val key: String get() = albumKey(title, artist)
    val cover: LocalTrack get() = tracks.firstOrNull { it.hasCover } ?: tracks.first()
    val durationMs: Long get() = tracks.sumOf { it.durationMs }
    val lossless: Boolean get() = tracks.all { it.lossless }
    val hiRes: Boolean get() = tracks.any { (it.bitDepth ?: 0) > 16 || (it.sampleRate ?: 0) > 48_000 }
    val format: String get() = tracks.first().quality
    val formatFamily: FormatFamily get() = formatFamily(tracks.first())
    val compilation: Boolean get() = artist.equals("Various artists", true) || artist.equals("Various Artists", true)
}

fun albumKey(title: String, artist: String) = "$artist\u0000$title"

enum class FormatFamily(val label: String) { CD("FLAC · CD quality"), HIRES("FLAC · hi-res"), LOSSY("MP3 · AAC"), OTHER("Other") }

fun formatFamily(t: LocalTrack): FormatFamily = when {
    t.lossless && ((t.bitDepth ?: 16) > 16 || (t.sampleRate ?: 44_100) > 48_000) -> FormatFamily.HIRES
    t.lossless -> FormatFamily.CD
    t.codec != null -> FormatFamily.LOSSY
    else -> FormatFamily.OTHER
}

/** The families genres fold into (Figma "Genres"), with each one's colour. */
enum class GenreFamily(val label: String, val color: Long, val darkColor: Long, val words: List<String>) {
    HIPHOP("Hip hop", 0xFF6B3FA0, 0xFF5A358A, listOf("hip hop", "hip-hop", "rap", "trap", "drill", "grime", "boom bap", "crunk")),
    RNB("R&B", 0xFFB0407A, 0xFF8E3462, listOf("r&b", "rnb", "rhythm and blues", "neo soul", "neo-soul")),
    POP("Pop", 0xFF5A4FCF, 0xFF4A41A8, listOf("pop", "k-pop", "synthpop", "dance-pop")),
    ELECTRONIC("Electronic", 0xFF2F7F8F, 0xFF286C79, listOf("electronic", "house", "techno", "edm", "dance", "ambient", "synth", "dubstep", "trance", "downtempo", "electro", "drum and bass")),
    ROCK("Rock", 0xFFB5652A, 0xFF955323, listOf("rock", "metal", "punk", "indie", "alternative", "grunge", "emo")),
    SOUL("Soul & funk", 0xFF3E7A4A, 0xFF33653D, listOf("soul", "funk", "gospel", "disco", "motown")),
    OTHER("Other", 0xFF6B6F7A, 0xFF55585F, emptyList());

    companion object {
        fun of(genre: String?): GenreFamily {
            val g = genre?.lowercase()?.trim() ?: return OTHER
            // R&B and soul before pop and rock: "pop rap" is hip hop, "soul" is soul.
            return listOf(HIPHOP, RNB, SOUL, ELECTRONIC, ROCK, POP).firstOrNull { f -> f.words.any { w -> g.contains(w) } } ?: OTHER
        }
    }
}

/** Everything the Rich screens count and group, made once per change of the library or its plays. */
class LibraryIndex(
    val tracks: List<LocalTrack>,
    private val stats: Map<String, PlayStat>,
) {
    val albums: List<AlbumEntry> = tracks.groupBy { albumKey(it.album, it.albumArtist ?: it.artist) }.map { (_, ts) ->
        val sorted = ts.sortedWith(compareBy({ it.discNumber ?: 0 }, { it.trackNumber ?: 0 }, { it.title.lowercase() }))
        val first = sorted.first()
        AlbumEntry(
            title = first.album,
            artist = first.albumArtist ?: first.artist,
            tracks = sorted,
            year = sorted.mapNotNull { it.year }.maxOrNull(),
            genre = sorted.mapNotNull { it.genre }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key,
            added = sorted.maxOf { it.modified },
            plays = sorted.sumOf { stats[it.path]?.count ?: 0 },
            lastPlayed = sorted.maxOf { stats[it.path]?.lastPlayed ?: 0 },
        )
    }

    val albumByKey: Map<String, AlbumEntry> = albums.associateBy { it.key }

    val artists: List<String> = albums.map { it.artist }.distinct().sortedBy { it.lowercase() }

    fun albumsBy(artist: String): List<AlbumEntry> = albums.filter { it.artist.equals(artist, true) }.sortedByDescending { it.year ?: 0 }

    /** Songs the artist sings on: their own, and the ones they're featured on. */
    fun tracksBy(artist: String): List<LocalTrack> = tracks.filter { it.artist.contains(artist, true) || (it.albumArtist ?: "").equals(artist, true) }

    fun plays(path: String): Int = stats[path]?.count ?: 0
    fun lastPlayed(path: String): Long = stats[path]?.lastPlayed ?: 0

    fun artistPlays(artist: String): Int = tracksBy(artist).sumOf { plays(it.path) }

    val composers: List<String> = emptyList()

    /** Genre → album count, from the tags. */
    val genres: Map<String, List<AlbumEntry>> = albums.filter { it.genre != null }.groupBy { normalizeGenre(it.genre!!) }

    fun family(f: GenreFamily): Map<String, List<AlbumEntry>> = genres.filterKeys { GenreFamily.of(it) == f }

    val families: List<Pair<GenreFamily, List<AlbumEntry>>> =
        GenreFamily.entries.map { f -> f to albums.filter { a -> GenreFamily.of(a.genre) == f && a.genre != null } }.filter { it.second.isNotEmpty() }

    /** People credited in titles: "(feat. X)", "X & Y". */
    fun featured(t: LocalTrack): List<String> {
        val m = Regex("""\((?:feat\.?|ft\.?|with) ([^)]+)\)""", RegexOption.IGNORE_CASE).find(t.title)?.groupValues?.get(1)
        val fromArtist = t.artist.split(Regex(""",|&| x | feat\.? | ft\.? """, RegexOption.IGNORE_CASE)).map { it.trim() }.filter { it.isNotBlank() }
        val fromTitle = m?.split(Regex(""",|&| and """))?.map { it.trim() }?.filter { it.isNotBlank() } ?: emptyList()
        return (fromArtist.drop(1) + fromTitle).distinct()
    }

    companion object {
        fun normalizeGenre(g: String): String = g.trim().split(Regex("[;/]")).first().trim()
            .replaceFirstChar { it.uppercase() }
    }
}

/** "3 h 12 min", "54 min". */
fun longDuration(ms: Long): String {
    val min = ms / 60_000
    return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
}

/** "now", "2 h ago", "yesterday", "Wed", "12 Mar". */
fun agoLabel(at: Long, now: Long = System.currentTimeMillis()): String {
    if (at <= 0) return ""
    val d = now - at
    val min = d / 60_000
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = at }
    val today = java.util.Calendar.getInstance().apply { timeInMillis = now }
    val days = (today.get(java.util.Calendar.DAY_OF_YEAR) - cal.get(java.util.Calendar.DAY_OF_YEAR)) +
        365 * (today.get(java.util.Calendar.YEAR) - cal.get(java.util.Calendar.YEAR))
    return when {
        min < 10 -> "now"
        min < 60 -> "$min min ago"
        days == 0 -> "${min / 60} h ago"
        days == 1 -> "yesterday"
        days < 7 -> java.text.SimpleDateFormat("EEE", java.util.Locale.ENGLISH).format(at)
        else -> java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH).format(at)
    }
}

fun dateLabel(at: Long, pattern: String = "d MMM yyyy"): String = if (at <= 0) "" else java.text.SimpleDateFormat(pattern, java.util.Locale.ENGLISH).format(at)

/** "1,284". */
fun grouped(n: Int): String = "%,d".format(java.util.Locale.ENGLISH, n)
