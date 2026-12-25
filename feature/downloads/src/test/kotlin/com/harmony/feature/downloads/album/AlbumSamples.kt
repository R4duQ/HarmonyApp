package com.harmony.feature.downloads.album

import com.harmony.domain.library.repository.AlbumJourney
import com.harmony.domain.library.repository.AlbumJourneyTrack
import com.harmony.feature.downloads.ActiveDownload
import com.harmony.feature.downloads.AlbumBatches
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.AlbumTrackStatus
import com.harmony.feature.downloads.AlbumWork
import com.harmony.feature.downloads.SpotiFlacOutputFormat

/** "Harbour Lights" in the states of the Figma frames (DL · Album). */
internal object AlbumSamples {
    private val songs = listOf(
        "Night Ferry" to 168, "Harbour Lights" to 235, "Paper Coast" to 252, "Blue Hour Radio" to 283, "Salt & Static" to 242,
        "Orchard Lane" to 222, "Soft Machines" to 310, "Low Tide" to 211, "Last Boat Home" to 361,
    )
    val editions = listOf(
        AlbumEdition("1", "Harbour Lights", "Mira Sol", "", 9, "album"),
        AlbumEdition("2", "Harbour Lights (Deluxe Edition)", "Mira Sol", "", 12, "album"),
        AlbumEdition("3", "Harbour Lights (2022 Remaster)", "Mira Sol", "", 9, "album"),
    )

    fun state(
        queued: Boolean = false,
        work: AlbumWork = if (queued) AlbumWork.RUNNING else AlbumWork.NONE,
        choosing: Boolean = false,
        editions: List<AlbumEdition> = emptyList(),
        live: ActiveDownload? = null,
        change: (Int, AlbumJourneyTrack) -> AlbumJourneyTrack = { _, t -> t },
    ): AlbumPageState {
        val album = AlbumJourney(
            "a", "Harbour Lights", "Mira Sol", "", "1",
            songs.mapIndexed { i, (title, s) -> change(i + 1, AlbumJourneyTrack("${i + 1}", title, "Mira Sol", s * 1000L, 1, i + 1)) },
            format = SpotiFlacOutputFormat.FLAC_HI_RES_96.name, releaseDate = "2021-04-02", queuedAt = if (queued) 1L else 0L,
        )
        return AlbumPageState(
            title = album.title, artist = album.artist, editionId = "1", editions = editions, choosing = choosing,
            album = AlbumBatches.of(album, work, processing = queued, live = live),
        )
    }

    fun here(t: AlbumJourneyTrack, status: String = AlbumTrackStatus.DOWNLOADED, note: String? = null) =
        t.copy(uri = "content://${t.id}", downloaded = status != AlbumTrackStatus.IN_LIBRARY, status = status, error = note)

    val ready = state(editions = editions)
    val choosing = state(choosing = true) { n, t ->
        if (n == 3) here(t, AlbumTrackStatus.IN_LIBRARY) else t.copy(selectedForDownload = n != 6 && n != 8)
    }
    val getting = state(
        queued = true,
        live = ActiveDownload("Blue Hour Radio", "Mornye", "Downloading", 0.34f, albumId = "a", trackId = "4"),
    ) { n, t ->
        when {
            n < 3 -> here(t)
            n == 3 -> here(t, note = "#ADDED_IN_CD")
            n == 4 -> t.copy(status = AlbumTrackStatus.DOWNLOADING)
            else -> t
        }
    }
    val partial = state { n, t -> if (n == 8) t.copy(status = AlbumTrackStatus.NEEDS_RETRY, error = "#NOT_FOUND") else here(t) }
    val done = state { _, t -> here(t) }
    val paused = state { n, t -> if (n < 4) here(t) else t.copy(status = AlbumTrackStatus.PAUSED) }
    val needsCheck = state { n, t -> if (n < 4) here(t) else t.copy(status = AlbumTrackStatus.VERIFY) }
    val ownedSome = state { n, t -> if (n < 8) here(t, AlbumTrackStatus.IN_LIBRARY) else t }
    val leftOut = state { n, t -> if (n < 7) here(t) else t.copy(selectedForDownload = false, status = AlbumTrackStatus.SKIPPED) }
}
