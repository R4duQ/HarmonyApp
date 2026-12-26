package com.harmony.data.analysis.discogs

import kotlin.math.exp

/**
 * Official 400-style taxonomy of Essentia's discogs-effnet-bsdynamic-1 model
 * (MTG-UPF, CC BY-NC-SA 4.0) plus lightweight mapping to Harmony's 11
 * [com.harmony.core.model.MoodFilter] axes.
 *
 * Mood array index order matches MoodFilter.entries:
 *   0 HAPPY, 1 SAD, 2 CALM, 3 DARK, 4 AGGRESSIVE, 5 RELAXING,
 *   6 EPIC, 7 EMOTIONAL, 8 FOCUS, 9 WORKOUT, 10 PARTY
 */
object DiscogsStyleTaxonomy {

    val CLASSES: List<String> = listOf(
        "Blues---Boogie Woogie",
        "Blues---Chicago Blues",
        "Blues---Country Blues",
        "Blues---Delta Blues",
        "Blues---Electric Blues",
        "Blues---Harmonica Blues",
        "Blues---Jump Blues",
        "Blues---Louisiana Blues",
        "Blues---Modern Electric Blues",
        "Blues---Piano Blues",
        "Blues---Rhythm & Blues",
        "Blues---Texas Blues",
        "Brass & Military---Brass Band",
        "Brass & Military---Marches",
        "Brass & Military---Military",
        "Children's---Educational",
        "Children's---Nursery Rhymes",
        "Children's---Story",
        "Classical---Baroque",
        "Classical---Choral",
        "Classical---Classical",
        "Classical---Contemporary",
        "Classical---Impressionist",
        "Classical---Medieval",
        "Classical---Modern",
        "Classical---Neo-Classical",
        "Classical---Neo-Romantic",
        "Classical---Opera",
        "Classical---Post-Modern",
        "Classical---Renaissance",
        "Classical---Romantic",
        "Electronic---Abstract",
        "Electronic---Acid",
        "Electronic---Acid House",
        "Electronic---Acid Jazz",
        "Electronic---Ambient",
        "Electronic---Bassline",
        "Electronic---Beatdown",
        "Electronic---Berlin-School",
        "Electronic---Big Beat",
        "Electronic---Bleep",
        "Electronic---Breakbeat",
        "Electronic---Breakcore",
        "Electronic---Breaks",
        "Electronic---Broken Beat",
        "Electronic---Chillwave",
        "Electronic---Chiptune",
        "Electronic---Dance-pop",
        "Electronic---Dark Ambient",
        "Electronic---Darkwave",
        "Electronic---Deep House",
        "Electronic---Deep Techno",
        "Electronic---Disco",
        "Electronic---Disco Polo",
        "Electronic---Donk",
        "Electronic---Downtempo",
        "Electronic---Drone",
        "Electronic---Drum n Bass",
        "Electronic---Dub",
        "Electronic---Dub Techno",
        "Electronic---Dubstep",
        "Electronic---Dungeon Synth",
        "Electronic---EBM",
        "Electronic---Electro",
        "Electronic---Electro House",
        "Electronic---Electroclash",
        "Electronic---Euro House",
        "Electronic---Euro-Disco",
        "Electronic---Eurobeat",
        "Electronic---Eurodance",
        "Electronic---Experimental",
        "Electronic---Freestyle",
        "Electronic---Future Jazz",
        "Electronic---Gabber",
        "Electronic---Garage House",
        "Electronic---Ghetto",
        "Electronic---Ghetto House",
        "Electronic---Glitch",
        "Electronic---Goa Trance",
        "Electronic---Grime",
        "Electronic---Halftime",
        "Electronic---Hands Up",
        "Electronic---Happy Hardcore",
        "Electronic---Hard House",
        "Electronic---Hard Techno",
        "Electronic---Hard Trance",
        "Electronic---Hardcore",
        "Electronic---Hardstyle",
        "Electronic---Hi NRG",
        "Electronic---Hip Hop",
        "Electronic---Hip-House",
        "Electronic---House",
        "Electronic---IDM",
        "Electronic---Illbient",
        "Electronic---Industrial",
        "Electronic---Italo House",
        "Electronic---Italo-Disco",
        "Electronic---Italodance",
        "Electronic---Jazzdance",
        "Electronic---Juke",
        "Electronic---Jumpstyle",
        "Electronic---Jungle",
        "Electronic---Latin",
        "Electronic---Leftfield",
        "Electronic---Makina",
        "Electronic---Minimal",
        "Electronic---Minimal Techno",
        "Electronic---Modern Classical",
        "Electronic---Musique Concrète",
        "Electronic---Neofolk",
        "Electronic---New Age",
        "Electronic---New Beat",
        "Electronic---New Wave",
        "Electronic---Noise",
        "Electronic---Nu-Disco",
        "Electronic---Power Electronics",
        "Electronic---Progressive Breaks",
        "Electronic---Progressive House",
        "Electronic---Progressive Trance",
        "Electronic---Psy-Trance",
        "Electronic---Rhythmic Noise",
        "Electronic---Schranz",
        "Electronic---Sound Collage",
        "Electronic---Speed Garage",
        "Electronic---Speedcore",
        "Electronic---Synth-pop",
        "Electronic---Synthwave",
        "Electronic---Tech House",
        "Electronic---Tech Trance",
        "Electronic---Techno",
        "Electronic---Trance",
        "Electronic---Tribal",
        "Electronic---Tribal House",
        "Electronic---Trip Hop",
        "Electronic---Tropical House",
        "Electronic---UK Garage",
        "Electronic---Vaporwave",
        "Folk, World, & Country---African",
        "Folk, World, & Country---Bluegrass",
        "Folk, World, & Country---Cajun",
        "Folk, World, & Country---Canzone Napoletana",
        "Folk, World, & Country---Catalan Music",
        "Folk, World, & Country---Celtic",
        "Folk, World, & Country---Country",
        "Folk, World, & Country---Fado",
        "Folk, World, & Country---Flamenco",
        "Folk, World, & Country---Folk",
        "Folk, World, & Country---Gospel",
        "Folk, World, & Country---Highlife",
        "Folk, World, & Country---Hillbilly",
        "Folk, World, & Country---Hindustani",
        "Folk, World, & Country---Honky Tonk",
        "Folk, World, & Country---Indian Classical",
        "Folk, World, & Country---Laïkó",
        "Folk, World, & Country---Nordic",
        "Folk, World, & Country---Pacific",
        "Folk, World, & Country---Polka",
        "Folk, World, & Country---Raï",
        "Folk, World, & Country---Romani",
        "Folk, World, & Country---Soukous",
        "Folk, World, & Country---Séga",
        "Folk, World, & Country---Volksmusik",
        "Folk, World, & Country---Zouk",
        "Folk, World, & Country---Éntekhno",
        "Funk / Soul---Afrobeat",
        "Funk / Soul---Boogie",
        "Funk / Soul---Contemporary R&B",
        "Funk / Soul---Disco",
        "Funk / Soul---Free Funk",
        "Funk / Soul---Funk",
        "Funk / Soul---Gospel",
        "Funk / Soul---Neo Soul",
        "Funk / Soul---New Jack Swing",
        "Funk / Soul---P.Funk",
        "Funk / Soul---Psychedelic",
        "Funk / Soul---Rhythm & Blues",
        "Funk / Soul---Soul",
        "Funk / Soul---Swingbeat",
        "Funk / Soul---UK Street Soul",
        "Hip Hop---Bass Music",
        "Hip Hop---Boom Bap",
        "Hip Hop---Bounce",
        "Hip Hop---Britcore",
        "Hip Hop---Cloud Rap",
        "Hip Hop---Conscious",
        "Hip Hop---Crunk",
        "Hip Hop---Cut-up/DJ",
        "Hip Hop---DJ Battle Tool",
        "Hip Hop---Electro",
        "Hip Hop---G-Funk",
        "Hip Hop---Gangsta",
        "Hip Hop---Grime",
        "Hip Hop---Hardcore Hip-Hop",
        "Hip Hop---Horrorcore",
        "Hip Hop---Instrumental",
        "Hip Hop---Jazzy Hip-Hop",
        "Hip Hop---Miami Bass",
        "Hip Hop---Pop Rap",
        "Hip Hop---Ragga HipHop",
        "Hip Hop---RnB/Swing",
        "Hip Hop---Screw",
        "Hip Hop---Thug Rap",
        "Hip Hop---Trap",
        "Hip Hop---Trip Hop",
        "Hip Hop---Turntablism",
        "Jazz---Afro-Cuban Jazz",
        "Jazz---Afrobeat",
        "Jazz---Avant-garde Jazz",
        "Jazz---Big Band",
        "Jazz---Bop",
        "Jazz---Bossa Nova",
        "Jazz---Contemporary Jazz",
        "Jazz---Cool Jazz",
        "Jazz---Dixieland",
        "Jazz---Easy Listening",
        "Jazz---Free Improvisation",
        "Jazz---Free Jazz",
        "Jazz---Fusion",
        "Jazz---Gypsy Jazz",
        "Jazz---Hard Bop",
        "Jazz---Jazz-Funk",
        "Jazz---Jazz-Rock",
        "Jazz---Latin Jazz",
        "Jazz---Modal",
        "Jazz---Post Bop",
        "Jazz---Ragtime",
        "Jazz---Smooth Jazz",
        "Jazz---Soul-Jazz",
        "Jazz---Space-Age",
        "Jazz---Swing",
        "Latin---Afro-Cuban",
        "Latin---Baião",
        "Latin---Batucada",
        "Latin---Beguine",
        "Latin---Bolero",
        "Latin---Boogaloo",
        "Latin---Bossanova",
        "Latin---Cha-Cha",
        "Latin---Charanga",
        "Latin---Compas",
        "Latin---Cubano",
        "Latin---Cumbia",
        "Latin---Descarga",
        "Latin---Forró",
        "Latin---Guaguancó",
        "Latin---Guajira",
        "Latin---Guaracha",
        "Latin---MPB",
        "Latin---Mambo",
        "Latin---Mariachi",
        "Latin---Merengue",
        "Latin---Norteño",
        "Latin---Nueva Cancion",
        "Latin---Pachanga",
        "Latin---Porro",
        "Latin---Ranchera",
        "Latin---Reggaeton",
        "Latin---Rumba",
        "Latin---Salsa",
        "Latin---Samba",
        "Latin---Son",
        "Latin---Son Montuno",
        "Latin---Tango",
        "Latin---Tejano",
        "Latin---Vallenato",
        "Non-Music---Audiobook",
        "Non-Music---Comedy",
        "Non-Music---Dialogue",
        "Non-Music---Education",
        "Non-Music---Field Recording",
        "Non-Music---Interview",
        "Non-Music---Monolog",
        "Non-Music---Poetry",
        "Non-Music---Political",
        "Non-Music---Promotional",
        "Non-Music---Radioplay",
        "Non-Music---Religious",
        "Non-Music---Spoken Word",
        "Pop---Ballad",
        "Pop---Bollywood",
        "Pop---Bubblegum",
        "Pop---Chanson",
        "Pop---City Pop",
        "Pop---Europop",
        "Pop---Indie Pop",
        "Pop---J-pop",
        "Pop---K-pop",
        "Pop---Kayōkyoku",
        "Pop---Light Music",
        "Pop---Music Hall",
        "Pop---Novelty",
        "Pop---Parody",
        "Pop---Schlager",
        "Pop---Vocal",
        "Reggae---Calypso",
        "Reggae---Dancehall",
        "Reggae---Dub",
        "Reggae---Lovers Rock",
        "Reggae---Ragga",
        "Reggae---Reggae",
        "Reggae---Reggae-Pop",
        "Reggae---Rocksteady",
        "Reggae---Roots Reggae",
        "Reggae---Ska",
        "Reggae---Soca",
        "Rock---AOR",
        "Rock---Acid Rock",
        "Rock---Acoustic",
        "Rock---Alternative Rock",
        "Rock---Arena Rock",
        "Rock---Art Rock",
        "Rock---Atmospheric Black Metal",
        "Rock---Avantgarde",
        "Rock---Beat",
        "Rock---Black Metal",
        "Rock---Blues Rock",
        "Rock---Brit Pop",
        "Rock---Classic Rock",
        "Rock---Coldwave",
        "Rock---Country Rock",
        "Rock---Crust",
        "Rock---Death Metal",
        "Rock---Deathcore",
        "Rock---Deathrock",
        "Rock---Depressive Black Metal",
        "Rock---Doo Wop",
        "Rock---Doom Metal",
        "Rock---Dream Pop",
        "Rock---Emo",
        "Rock---Ethereal",
        "Rock---Experimental",
        "Rock---Folk Metal",
        "Rock---Folk Rock",
        "Rock---Funeral Doom Metal",
        "Rock---Funk Metal",
        "Rock---Garage Rock",
        "Rock---Glam",
        "Rock---Goregrind",
        "Rock---Goth Rock",
        "Rock---Gothic Metal",
        "Rock---Grindcore",
        "Rock---Grunge",
        "Rock---Hard Rock",
        "Rock---Hardcore",
        "Rock---Heavy Metal",
        "Rock---Indie Rock",
        "Rock---Industrial",
        "Rock---Krautrock",
        "Rock---Lo-Fi",
        "Rock---Lounge",
        "Rock---Math Rock",
        "Rock---Melodic Death Metal",
        "Rock---Melodic Hardcore",
        "Rock---Metalcore",
        "Rock---Mod",
        "Rock---Neofolk",
        "Rock---New Wave",
        "Rock---No Wave",
        "Rock---Noise",
        "Rock---Noisecore",
        "Rock---Nu Metal",
        "Rock---Oi",
        "Rock---Parody",
        "Rock---Pop Punk",
        "Rock---Pop Rock",
        "Rock---Pornogrind",
        "Rock---Post Rock",
        "Rock---Post-Hardcore",
        "Rock---Post-Metal",
        "Rock---Post-Punk",
        "Rock---Power Metal",
        "Rock---Power Pop",
        "Rock---Power Violence",
        "Rock---Prog Rock",
        "Rock---Progressive Metal",
        "Rock---Psychedelic Rock",
        "Rock---Psychobilly",
        "Rock---Pub Rock",
        "Rock---Punk",
        "Rock---Rock & Roll",
        "Rock---Rockabilly",
        "Rock---Shoegaze",
        "Rock---Ska",
        "Rock---Sludge Metal",
        "Rock---Soft Rock",
        "Rock---Southern Rock",
        "Rock---Space Rock",
        "Rock---Speed Metal",
        "Rock---Stoner Rock",
        "Rock---Surf",
        "Rock---Symphonic Rock",
        "Rock---Technical Death Metal",
        "Rock---Thrash",
        "Rock---Twist",
        "Rock---Viking Metal",
        "Rock---Yé-Yé",
        "Stage & Screen---Musical",
        "Stage & Screen---Score",
        "Stage & Screen---Soundtrack",
        "Stage & Screen---Theme",
    )

    private const val MOOD_HAPPY = 0
    private const val MOOD_SAD = 1
    private const val MOOD_CALM = 2
    private const val MOOD_DARK = 3
    private const val MOOD_AGGRESSIVE = 4
    private const val MOOD_RELAXING = 5
    private const val MOOD_EPIC = 6
    private const val MOOD_EMOTIONAL = 7
    private const val MOOD_FOCUS = 8
    private const val MOOD_WORKOUT = 9
    private const val MOOD_PARTY = 10
    const val MOOD_COUNT = 11

    // Precomputed sparse (moodIndex, weight) affinities for each of the 400 classes.
    private val classMoodAffinities: Array<IntArray> = Array(CLASSES.size) { idx ->
        buildMoodMasks(CLASSES[idx])
    }
    private val classMoodWeights: Array<FloatArray> = Array(CLASSES.size) { idx ->
        buildMoodWeights(CLASSES[idx])
    }

    /** Returns top-[k] clean subgenre names (part after "---") meeting [minProb]. */
    fun topStyleLabels(probs: FloatArray, k: Int = 3, minProb: Float = 0.05f): List<String> {
        val count = minOf(probs.size, CLASSES.size)
        return (0 until count)
            .filter { probs[it].isFinite() && probs[it] >= minProb }
            .sortedByDescending { probs[it] }
            .take(k)
            .map { idx ->
                val raw = CLASSES[idx]
                raw.substringAfter("---", raw)
            }
    }

    /**
     * Maps a 400-class Discogs probability vector to 11 soft mood affinities in
     * [0f, 1f], matching MoodFilter.entries order exactly.
     */
    fun deriveMoodScores(probs: FloatArray): FloatArray {
        val sums = FloatArray(MOOD_COUNT)
        val count = minOf(probs.size, CLASSES.size)
        for (i in 0 until count) {
            val p = probs[i]
            if (!p.isFinite() || p <= 0.001f) continue
            val moods = classMoodAffinities[i]
            val weights = classMoodWeights[i]
            for (j in moods.indices) {
                sums[moods[j]] += p * weights[j]
            }
        }
        return FloatArray(MOOD_COUNT) { m ->
            (1.0 - exp(-3.5 * sums[m].coerceAtLeast(0f).toDouble())).toFloat().coerceIn(0f, 1f)
        }
    }

    private fun buildMoodList(label: String): List<Pair<Int, Float>> {
        val l = label.lowercase()
        val hits = LinkedHashMap<Int, Float>()
        fun add(mood: Int, w: Float) {
            val prev = hits[mood] ?: 0f
            if (w > prev) hits[mood] = w
        }

        // HAPPY
        if (l.containsAny("pop", "disco", "funk", "boogie", "ska", "reggae", "bossa", "salsa", "samba", "calypso", "soca", "happy", "bubblegum", "dance-pop", "eurodance", "italo-disco", "nu-disco", "swing", "soul", "gospel", "cumbia", "merengue", "afrobeat", "highlife", "soukous", "k-pop", "j-pop")) {
            add(MOOD_HAPPY, 0.85f)
        }
        // SAD
        if (l.containsAny("blues", "sad", "melanchol", "depressive", "funeral", "torch", "chanson", "fado", "requiem", "lullaby", "slowcore", "emo", "goth", "ballad", "country", "tango", "nocturne")) {
            add(MOOD_SAD, 0.9f)
        }
        // CALM
        if (l.containsAny("ambient", "new age", "drone", "minimal", "downtempo", "chill", "lounge", "easy listening", "quiet", "acoustic", "baroque", "classical", "impressionist", "renaissance", "medieval", "folk", "bossa", "cool jazz", "smooth jazz", "lullaby", "dub", "lovers rock")) {
            add(MOOD_CALM, 0.95f)
        }
        // DARK
        if (l.containsAny("dark", "goth", "black metal", "doom", "sludge", "industrial", "ebm", "coldwave", "witch", "dungeon", "drone", "no wave", "noise", "illbient", "trip hop", "dubstep", "power electronics", "death", "horror", "post-punk")) {
            add(MOOD_DARK, 0.95f)
        }
        // AGGRESSIVE
        if (l.containsAny("metal", "thrash", "death", "grind", "hardcore", "punk", "oi", "crust", "gabber", "speedcore", "breakcore", "power violence", "noise", "industrial", "ebm", "hardstyle", "schranz", "drill", "grime", "crunk", "rap rock", "nu metal", "sludge")) {
            add(MOOD_AGGRESSIVE, 1.0f)
        }
        // RELAXING
        if (l.containsAny("ambient", "new age", "downtempo", "chill", "relax", "lounge", "smooth jazz", "cool jazz", "bossa", "lovers rock", "reggae", "dub", "soft rock", "acoustic", "neo-classical", "modern classical", "folk", "trip hop", "dream pop", "shoegaze", "lo-fi")) {
            add(MOOD_RELAXING, 0.95f)
        }
        // EPIC
        if (l.containsAny("epic", "symphonic", "score", "soundtrack", "theme", "opera", "choral", "romantic", "orchestr", "prog rock", "progressive metal", "post rock", "post-metal", "power metal", "arena rock", "trance", "psy-trance", "goa", "space rock", "art rock")) {
            add(MOOD_EPIC, 0.95f)
        }
        // EMOTIONAL
        if (l.containsAny("soul", "ballad", "emo", "emotional", "neo-romantic", "romantic", "gospel", "rnb", "rhythm & blues", "contemporary r&b", "fado", "chanson", "dream pop", "shoegaze", "folk", "singer-songwriter", "blues", "classical", "opera", "soundtrack", "score", "neo-classical")) {
            add(MOOD_EMOTIONAL, 0.9f)
        }
        // FOCUS
        if (l.containsAny("ambient", "minimal", "modern classical", "neo-classical", "baroque", "classical", "berlin-school", "idm", "downtempo", "deep house", "dub techno", "cool jazz", "modal", "lo-fi", "post rock", "instrumental", "study", "drone", "new age", "contemporary jazz")) {
            add(MOOD_FOCUS, 0.9f)
        }
        // WORKOUT
        if (l.containsAny("drum n bass", "jungle", "techno", "hardcore", "hardstyle", "hard house", "hard trance", "trance", "psy-trance", "electro", "house", "hip hop", "trap", "rap", "grime", "thrash", "metal", "punk", "pop punk", "workout", "hi nrg", "eurobeat", "breakbeat", "breaks", "big beat", "dubstep", "bassline", "dance", "edm")) {
            add(MOOD_WORKOUT, 0.95f)
        }
        // PARTY
        if (l.containsAny("house", "disco", "dance", "eurodance", "italo", "nu-disco", "electro", "techno", "trance", "funk", "boogie", "party", "hip hop", "trap", "rnb", "pop", "dancehall", "reggaeton", "soca", "calypso", "salsa", "samba", "merengue", "latin", "afrobeat", "garage", "uk garage", "bassline", "juke", "freestyle", "hi nrg")) {
            add(MOOD_PARTY, 0.95f)
        }
        return hits.entries.map { it.key to it.value }
    }

    private fun buildMoodMasks(label: String): IntArray = buildMoodList(label).map { it.first }.toIntArray()
    private fun buildMoodWeights(label: String): FloatArray = buildMoodList(label).map { it.second }.toFloatArray()

    private fun String.containsAny(vararg needles: String): Boolean = needles.any { this.contains(it) }
}