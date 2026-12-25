package com.harmony.feature.downloads.activity

import java.util.Calendar

/** The rows of the Figma frames (design/figma/downloads), for the comparisons and the design shots. */
internal object ActivitySamples {
    val at1432 = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 14); set(Calendar.MINUTE, 32); set(Calendar.SECOND, 0)
    }.timeInMillis

    private fun song(title: String, state: ActivityState, action: ActivityAction, fraction: Float? = null) = ActivityItem(
        key = "song:$title", kind = ActivityKind.SONG, title = title, artworkUrl = "cover", state = state,
        fraction = fraction, action = action, target = ActivityTarget(jobId = title.hashCode().toLong(), songId = 1),
    )

    private fun album(state: ActivityState, action: ActivityAction, fraction: Float? = null) = ActivityItem(
        key = "album:harbour", kind = ActivityKind.ALBUM, title = "Harbour Lights", subtitle = "Mira Sol", artworkUrl = "cover",
        state = state, fraction = fraction, action = action, target = ActivityTarget(albumId = "harbour"),
    )

    val lateFerries = ActivityItem(
        key = "group:1", kind = ActivityKind.PLAYLIST, title = "Late Ferries", state = ActivityState.Waiting, songs = 30,
        action = ActivityAction.CANCEL, target = ActivityTarget(groupId = 1),
    )
    val waiting = { title: String -> song(title, ActivityState.Waiting, ActivityAction.CANCEL) }

    val running = DownloadActivity(
        gettingNow = listOf(
            song("Night Ferry", ActivityState.Getting(34), ActivityAction.PAUSE, 92 / 241f),
            album(ActivityState.GroupGetting(4, 9), ActivityAction.PAUSE, 119 / 241f),
            ActivityItem(
                key = "discover", kind = ActivityKind.DISCOVER, title = "Sunday picks", state = ActivityState.GroupGetting(2, 9),
                fraction = 59 / 241f,
            ),
        ),
        upNext = listOf(lateFerries, waiting("Blue Hour Radio"), waiting("Orchard Lane")),
        doneToday = listOf(
            song("Salt & Static", ActivityState.Added(lower = "CD"), ActivityAction.PLAY),
            song("Paper Moons", ActivityState.Added(), ActivityAction.PLAY),
        ),
    )

    val needsYou = DownloadActivity(
        needsYou = listOf(
            song("Salt & Static", ActivityState.NeedsCheck("Tidal", null), ActivityAction.CHECK),
            album(ActivityState.NeedsCheck("Tidal", null), ActivityAction.NONE),
        ),
        gettingNow = listOf(song("Orchard Lane", ActivityState.Getting(62, "Soulseek"), ActivityAction.PAUSE, 92 / 241f)),
        upNext = listOf(waiting("Blue Hour Radio"), lateFerries),
        notices = listOf(ActivityNotice.Check("Tidal", null)),
    )

    val slowed = DownloadActivity(
        gettingNow = listOf(
            song("Orchard Lane", ActivityState.Slowed("Tidal", at1432), ActivityAction.PAUSE),
            album(ActivityState.Slowed(null, at1432), ActivityAction.PAUSE, 119 / 241f),
        ),
        upNext = listOf(waiting("Blue Hour Radio"), waiting("Night Ferries"), lateFerries),
        notices = listOf(ActivityNotice.Slowed("Tidal", at1432)),
    )

    val failed = DownloadActivity(
        didntWork = listOf(
            // Not in lossless, not on Soulseek: the card that offers YouTube (R11).
            ActivityItem(
                key = "song:night-ferry-failed", kind = ActivityKind.SONG, title = "Night Ferry", artworkUrl = "cover",
                state = ActivityState.Failed(com.harmony.feature.downloads.queue.DownloadReason.Problem.NOTHING_ANYWHERE),
                action = ActivityAction.TRY_YOUTUBE, target = ActivityTarget(jobId = 77, songId = 1),
            ),
            ActivityItem(
                key = "album:lowtide", kind = ActivityKind.ALBUM, title = "Low Tide Choir", artworkUrl = "cover",
                state = ActivityState.Partial(8, 9), action = ActivityAction.RETRY, target = ActivityTarget(albumId = "lowtide"),
            ),
            song("Last Boat Home", ActivityState.Failed(com.harmony.feature.downloads.queue.DownloadReason.Problem.INTEGRITY), ActivityAction.RETRY),
        ),
        doneToday = listOf(song("Night Ferry", ActivityState.Added(), ActivityAction.PLAY)),
        notices = listOf(ActivityNotice.FolderLost),
    )

    /** Only a lossy copy came (R12): kept until Get it anyway or Skip. */
    val lossy = DownloadActivity(
        needsYou = listOf(song("Low Tide", ActivityState.OnlyLossy(320), ActivityAction.GET_ANYWAY)),
        doneToday = listOf(
            song("Salt & Static", ActivityState.Added(lower = "CD"), ActivityAction.PLAY),
            song("Night Ferry", ActivityState.Added(), ActivityAction.PLAY),
        ),
    )

    val nothing = DownloadActivity(addedLately = 48, failedLately = 2)

    val sheet = DownloadActivity(
        needsYou = listOf(song("Salt & Static", ActivityState.NeedsCheck("Tidal", null), ActivityAction.CHECK)),
        gettingNow = running.gettingNow.take(2),
        upNext = listOf(waiting("Blue Hour Radio"), lateFerries),
    )

}
