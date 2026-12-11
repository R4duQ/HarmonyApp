package com.harmony.desktop.ui

import com.harmony.desktop.PlayStat
import com.harmony.desktop.library.LocalTrack
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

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

    val trackByPath: Map<String, LocalTrack> = tracks.associateBy { it.path }

    val artists: List<String> = albums.map { it.artist }.distinct().sortedBy { it.lowercase(Locale.ROOT) }

    private val albumsByArtistMap: Map<String, List<AlbumEntry>> =
        albums.groupBy { it.artist.lowercase(Locale.ROOT) }.mapValues { (_, list) -> list.sortedByDescending { it.year ?: 0 } }

    private val tracksByArtistMap: Map<String, List<LocalTrack>>
    private val artistPlaysMap: Map<String, Int>

    init {
        val byArtist = HashMap<String, ArrayList<LocalTrack>>()
        val playsByArtist = HashMap<String, Int>()
        for (t in tracks) {
            val p = stats[t.path]?.count ?: 0
            val seen = HashSet<String>(4)
            for (credit in artistCredits(t)) {
                val key = credit.lowercase(Locale.ROOT)
                if (seen.add(key)) {
                    byArtist.getOrPut(key) { ArrayList() }.add(t)
                    if (p > 0) playsByArtist[key] = (playsByArtist[key] ?: 0) + p
                }
            }
        }
        tracksByArtistMap = byArtist
        artistPlaysMap = playsByArtist
    }

    fun albumsBy(artist: String): List<AlbumEntry> = albumsByArtistMap[artist.lowercase(Locale.ROOT)].orEmpty()

    /** Songs the artist sings on: their own, and the ones they're featured on. */
    fun tracksBy(artist: String): List<LocalTrack> = tracksByArtistMap[artist.lowercase(Locale.ROOT)].orEmpty()

    fun plays(path: String): Int = stats[path]?.count ?: 0
    fun lastPlayed(path: String): Long = stats[path]?.lastPlayed ?: 0

    fun artistPlays(artist: String): Int = artistPlaysMap[artist.lowercase(Locale.ROOT)] ?: 0

    val composers: List<String> = emptyList()

    /** Genre → album count, from the tags. */
    val genres: Map<String, List<AlbumEntry>> = albums.filter { it.genre != null }.groupBy { normalizeGenre(it.genre!!) }

    fun family(f: GenreFamily): Map<String, List<AlbumEntry>> = genres.filterKeys { GenreFamily.of(it) == f }

    val families: List<Pair<GenreFamily, List<AlbumEntry>>> = run {
        val byFamily = albums.filter { it.genre != null }.groupBy { GenreFamily.of(it.genre) }
        GenreFamily.entries.mapNotNull { f -> byFamily[f]?.let { f to it } }
    }

    /** People credited in titles: "(feat. X)", "X & Y". */
    fun featured(t: LocalTrack): List<String> {
        val m = TITLE_FEAT.find(t.title)?.groupValues?.get(1)
        val fromArtist = t.artist.split(ARTIST_SPLIT).map { it.trim() }.filter { it.isNotBlank() }
        val fromTitle = m?.split(TITLE_FEAT_SPLIT)?.map { it.trim() }?.filter { it.isNotBlank() } ?: emptyList()
        return (fromArtist.drop(1) + fromTitle).distinct()
    }

    companion object {
        private val GENRE_SPLIT = Regex("[;/]")
        private val TITLE_FEAT = Regex("""[\[(](?:feat\.?|ft\.?|with)\s+([^)\]]+)[\])]""", RegexOption.IGNORE_CASE)
        private val ARTIST_SPLIT = Regex("""\s*[,;&]\s*|\s+(?:x|feat\.?|ft\.?|with)\s+""", RegexOption.IGNORE_CASE)
        private val TITLE_FEAT_SPLIT = Regex("""\s*[,;&]\s*|\s+and\s+""", RegexOption.IGNORE_CASE)

        fun normalizeGenre(g: String): String = g.trim().split(GENRE_SPLIT).first().trim()
            .replaceFirstChar { it.uppercase(Locale.ROOT) }

        fun normalizeGenres(g: String?): Set<String> {
            if (g.isNullOrBlank()) return emptySet()
            return g.split(GENRE_SPLIT)
                .mapNotNull { part -> part.trim().takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercase(Locale.ROOT) } }
                .toSet()
        }

        /** All credited artist tokens on [t]: albumArtist, full artist string, split artist credits, and title features. */
        fun artistCredits(t: LocalTrack): List<String> {
            val out = ArrayList<String>(4)
            t.albumArtist?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            val rawArtist = t.artist.trim()
            if (rawArtist.isNotEmpty()) {
                out.add(rawArtist)
                for (part in rawArtist.split(ARTIST_SPLIT)) {
                    val p = part.trim()
                    if (p.isNotEmpty() && !p.equals(rawArtist, true)) out.add(p)
                }
            }
            val titleFeat = TITLE_FEAT.find(t.title)?.groupValues?.get(1)
            if (!titleFeat.isNullOrBlank()) {
                for (part in titleFeat.split(TITLE_FEAT_SPLIT)) {
                    val p = part.trim()
                    if (p.isNotEmpty()) out.add(p)
                }
            }
            return out
        }

        fun hasArtist(t: LocalTrack, artist: String): Boolean =
            artistCredits(t).any { it.equals(artist, ignoreCase = true) }
    }
}

/** "3 h 12 min", "54 min". */
fun longDuration(ms: Long): String {
    val min = ms / 60_000
    return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
}

private val AGO_DAY_FMT = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
private val AGO_DATE_FMT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** "now", "2 h ago", "yesterday", "Wed", "12 Mar". */
fun agoLabel(at: Long, now: Long = System.currentTimeMillis()): String {
    if (at <= 0) return ""
    val d = (now - at).coerceAtLeast(0L)
    val min = d / 60_000
    val zone = ZoneId.systemDefault()
    val atZdt = Instant.ofEpochMilli(at).atZone(zone)
    val nowDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(atZdt.toLocalDate(), nowDate)
    return when {
        min < 10 -> "now"
        min < 60 -> "$min min ago"
        days == 0L -> "${min / 60} h ago"
        days == 1L -> "yesterday"
        days in 2L..6L -> atZdt.format(AGO_DAY_FMT)
        else -> atZdt.format(AGO_DATE_FMT)
    }
}

fun dateLabel(at: Long, pattern: String = "d MMM yyyy"): String =
    if (at <= 0) "" else Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH))

/** "1,284". */
fun grouped(n: Int): String = "%,d".format(Locale.ENGLISH, n)
