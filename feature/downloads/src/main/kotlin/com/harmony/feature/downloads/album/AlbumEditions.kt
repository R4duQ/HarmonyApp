package com.harmony.feature.downloads.album

import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.AlbumTrackMatcher

/** Which edition Harmony takes by itself, and what the others are called (D2, R7). */
object AlbumEditions {
    /**
     * Closest first: an album before a single of the same name, the plain
     * title before Deluxe and Remastered; otherwise as the search ranked them.
     */
    fun closestFirst(editions: List<AlbumEdition>, title: String): List<AlbumEdition> {
        val wanted = AlbumTrackMatcher.key(title)
        return editions.distinctBy { it.id }
            .sortedWith(compareBy({ it.recordType == "single" }, { AlbumTrackMatcher.key(it.title) != wanted }))
    }

    /** "Deluxe Edition" from "Harbour Lights (Deluxe Edition)"; null for the plain one. */
    fun label(title: String): String? = AlbumTrackMatcher.editionSuffix(title)
}
