package com.harmony.domain.library.dolby

import kotlinx.coroutines.flow.StateFlow

/**
 * The Dolby codecs a song's second version can be in. Harmony never decodes
 * them itself: the phone's own Dolby decoder does, or the song plays from its
 * FLAC as before.
 */
enum class DolbyCodec(
    /** What the player shows. */
    val label: String,
    /** The MIME types a phone's decoder has to support to play it. */
    val decoderMimeTypes: List<String>,
) {
    /** Dolby Digital Plus with Atmos objects (Tidal's Atmos; Amazon's when it says so). */
    EAC3_JOC("Dolby Atmos", listOf("audio/eac3-joc", "audio/eac3")),

    /** Dolby AC-4, Atmos when the stream is immersive. */
    AC4("Dolby Atmos", listOf("audio/ac4")),

    /** Dolby Digital Plus surround without Atmos objects. */
    EAC3("Dolby Digital Plus", listOf("audio/eac3")),
    ;

    val isAtmos: Boolean get() = this != EAC3

    companion object {
        fun fromName(name: String?): DolbyCodec? = entries.firstOrNull { it.name == name }
    }
}

/** A Dolby file kept next to a song's own file, as another version of the same song. */
data class DolbyVersion(
    /** The song it belongs to: its own (FLAC) file's URI. */
    val songUri: String,
    /** The Dolby file. */
    val uri: String,
    val codec: DolbyCodec,
    val channels: Int? = null,
    val sampleRateHz: Int? = null,
    val bitrateKbps: Int? = null,
    /** The download source it came from (tidal-web, amazon), when known. */
    val provider: String? = null,
    val addedAt: Long = 0L,
)

/** What this phone can decode. */
fun interface DolbyDecoders {
    fun canDecode(codec: DolbyCodec): Boolean
}

/**
 * The library's Dolby versions, and which of them the player uses now.
 *
 * A song plays from its Dolby version only when all three hold: there is one,
 * this phone has a decoder for it, and Dolby playback is switched on.
 * Otherwise it plays from its own file, as it always has.
 */
interface DolbyVersionRepository {
    /** Every Dolby version the library knows, by its song's [DolbyKeys.song]. */
    val versions: StateFlow<Map<String, DolbyVersion>>

    /** The versions the player plays now, by [DolbyKeys.song] (see the class comment). */
    val playable: StateFlow<Map<String, DolbyVersion>>

    fun playableFor(songUri: String): DolbyVersion? = playable.value[DolbyKeys.song(songUri)]

    /** Whether this phone can play [codec] at all. */
    fun canDecode(codec: DolbyCodec): Boolean

    /** Whether new downloads should also get the Dolby version, when there is one this phone can play. */
    suspend fun downloadsWanted(): Boolean

    suspend fun record(version: DolbyVersion)

    /** Forgets the version whose Dolby file is [uri] (it was deleted, or would not play). */
    suspend fun forget(uri: String)
}

/**
 * One key per song file. MediaStore names the same file
 * content://media/external/audio/media/42 when a download saves it and
 * content://media/external_primary/audio/media/42 when the scan lists it;
 * the row id is the file, so the key is the id.
 */
object DolbyKeys {
    private val mediaStoreAudio = Regex("^content://media/[^/]+/audio/media/(\\d+)$")

    fun song(uri: String): String = mediaStoreAudio.find(uri)?.let { "mediastore-audio:${it.groupValues[1]}" } ?: uri
}

/** Picks the version the player uses; kept apart so it can be tested without Android. */
object DolbyChoice {
    fun playable(
        versions: Map<String, DolbyVersion>,
        enabled: Boolean,
        decoders: DolbyDecoders,
    ): Map<String, DolbyVersion> =
        if (!enabled) emptyMap() else versions.filterValues { decoders.canDecode(it.codec) }
}

/**
 * Where Dolby versions are kept: "Music/Harmony/Dolby Atmos" in the phone's
 * storage, or a "Harmony Dolby Atmos" folder inside a download folder the
 * listener chose. The library scan leaves these folders out, so a song is not
 * listed twice; the versions are reached through their song.
 */
object DolbyFolders {
    const val MEDIA_STORE_PARENT = "Harmony"
    const val MEDIA_STORE_NAME = "Dolby Atmos"
    const val TREE_NAME = "Harmony Dolby Atmos"

    /** Whether [folder] (a relative path or a document id; '/', '\\' or ':' separated) is one of them or inside one. */
    fun contains(folder: String): Boolean {
        val segments = folder.split('/', '\\', ':').filter(String::isNotEmpty)
        return segments.any { it.equals(TREE_NAME, ignoreCase = true) } ||
            segments.zipWithNext().any { (a, b) ->
                a.equals(MEDIA_STORE_PARENT, ignoreCase = true) &&
                    b.equals(MEDIA_STORE_NAME, ignoreCase = true)
            }
    }
}
