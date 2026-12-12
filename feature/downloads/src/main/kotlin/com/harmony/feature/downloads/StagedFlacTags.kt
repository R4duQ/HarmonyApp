package com.harmony.feature.downloads

import java.io.File

/**
 * The tags and cover a downloaded FLAC still needs, kept by its staged file
 * until it is saved into the library.
 *
 * Tagging used to write the whole song once more in staging before it was
 * copied into the library. Now the download leaves its tags here, and
 * MusicDownloadRepository writes the tagged song straight into the library
 * (FlacMetadataWriter.write): one write instead of two. A file with nothing
 * here, or one that cannot be tagged, is saved as it is.
 */
internal object StagedFlacTags {
    class Pending(val tags: FlacMetadataWriter.Tags, val artwork: FlacMetadataWriter.Artwork?)

    /** Enough for every download that can be waiting to be saved at once. */
    private const val KEPT = 24

    private val pending = object : LinkedHashMap<String, Pending>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pending>?) = size > KEPT
    }

    @Synchronized
    fun put(file: File, tags: FlacMetadataWriter.Tags, artwork: FlacMetadataWriter.Artwork?) {
        pending[key(file)] = Pending(tags, artwork)
    }

    /** What [file] still needs; null when it needs nothing. */
    @Synchronized
    fun peek(file: File): Pending? = pending[key(file)]

    @Synchronized
    fun move(source: File, target: File) {
        pending.remove(key(source))?.let { pending[key(target)] = it }
    }

    /** Once [file] is saved, or will never be. */
    @Synchronized
    fun forget(file: File) {
        pending.remove(key(file))
    }

    private fun key(file: File): String = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
}
