package com.harmony.feature.downloads.activity

import com.harmony.core.database.entity.DownloadGroupEntity
import com.harmony.feature.downloads.ActiveDownload
import com.harmony.feature.downloads.AlbumBatch
import com.harmony.feature.downloads.AlbumBatchState
import com.harmony.feature.downloads.queue.DownloadJob
import com.harmony.feature.downloads.queue.DownloadJobKind
import com.harmony.feature.downloads.queue.DownloadJobState
import com.harmony.feature.downloads.queue.DownloadQueueRunner
import com.harmony.feature.downloads.queue.DownloadReason
import com.harmony.feature.downloads.queue.DownloadWaits
import com.harmony.feature.downloads.queue.QueueBanner
import com.harmony.feature.downloads.queue.SongDownloader

/** What a row is. */
enum class ActivityKind { SONG, ALBUM, PLAYLIST, DISCOVER }

/**
 * A row's state, in the words of rule R10 (docs/redesign/11-download-rules.md).
 * The screen turns each into its icon, tone and text, in both languages.
 */
sealed interface ActivityState {
    data object Waiting : ActivityState
    /** Asked, nothing measured yet. */
    data object Finding : ActivityState
    /** [percent] null while the size is not known. [source] is set when it is not the lossless sources ("Soulseek"). */
    data class Getting(val percent: Int?, val source: String? = null) : ActivityState
    /** An album or a playlist: song [current] of [total] is coming in. */
    data class GroupGetting(val current: Int, val total: Int) : ActivityState
    data class Slowed(val provider: String?, val untilMs: Long) : ActivityState
    data object Offline : ActivityState
    /** A source wants a quick check in the browser. [page] is the check's address, when known. */
    data class NeedsCheck(val provider: String?, val page: String?) : ActivityState
    data object SoulseekOffline : ActivityState
    /** Only a lossy copy came (R12): kept until the listener says [Get it anyway] or [Skip]. */
    data class OnlyLossy(val bitrateKbps: Int?) : ActivityState
    data object Paused : ActivityState
    /** [lower] is set when it came in below the quality asked for ("CD" for CD quality). */
    data class Added(val lower: String? = null) : ActivityState
    data object Owned : ActivityState
    data class Partial(val done: Int, val total: Int) : ActivityState
    data class Failed(val problem: DownloadReason.Problem) : ActivityState
}

/** The one thing a row offers (R11: one action). */
enum class ActivityAction {
    PAUSE, RESUME, CANCEL, CHECK, CONNECT_SOULSEEK, RETRY, PLAY, OPEN,
    /** Not in lossless and not on Soulseek: the YouTube audio instead, said to be lossy (R11). */
    TRY_YOUTUBE,
    /** Keep the lossy copy (R12); its row also offers Skip. */
    GET_ANYWAY,
    NONE,
}

/** Where a row's actions go: one of these is set. */
data class ActivityTarget(
    val jobId: Long? = null,
    val groupId: Long? = null,
    val albumId: String? = null,
    val songId: Long? = null,
    val playlistId: Long? = null,
)

data class ActivityItem(
    /** Stable across updates ("job:12", "album:abc", "group:3", "other:Night Ferry"). */
    val key: String,
    val kind: ActivityKind,
    val title: String,
    /** Shown after the title: the artist of an album, "from Spotify", "Discover". */
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val state: ActivityState,
    /** 0..1 under the row, or null for no bar. */
    val fraction: Float? = null,
    /** Songs behind a group that waits ("· 30 songs"). */
    val songs: Int? = null,
    val action: ActivityAction = ActivityAction.NONE,
    val target: ActivityTarget = ActivityTarget(),
    val updatedAt: Long = 0L,
)

/** A banner over the groups: one per source that waits, and one when the music folder is gone. */
sealed interface ActivityNotice {
    data class Check(val provider: String?, val page: String?) : ActivityNotice
    data class Slowed(val provider: String?, val untilMs: Long) : ActivityNotice
    data object FolderLost : ActivityNotice
}

/**
 * Everything Harmony is fetching, in the groups of §7 of the rules: the only
 * place that owns progress (R7). The Activity sheet shows the start of it and
 * the Downloads page all of it; every other screen mirrors its rows.
 */
data class DownloadActivity(
    val needsYou: List<ActivityItem> = emptyList(),
    val gettingNow: List<ActivityItem> = emptyList(),
    val upNext: List<ActivityItem> = emptyList(),
    val didntWork: List<ActivityItem> = emptyList(),
    val doneToday: List<ActivityItem> = emptyList(),
    val notices: List<ActivityNotice> = emptyList(),
    /** Songs added in the last 30 days and songs that didn't work in the last 7 (the history kept, R§7). */
    val addedLately: Int = 0,
    val failedLately: Int = 0,
) {
    /** Getting now and up next: what the Activity pill counts (songs and albums together). */
    val running: Int get() = gettingNow.size + upNext.size
    val isEmpty: Boolean get() = needsYou.isEmpty() && gettingNow.isEmpty() && upNext.isEmpty() &&
        didntWork.isEmpty() && doneToday.isEmpty()
    /** Something can be paused. */
    val canPauseAll: Boolean get() = (gettingNow + upNext).any { it.state !is ActivityState.Paused }
    /** Everything left is paused. */
    val canResumeAll: Boolean get() = !canPauseAll && upNext.any { it.state is ActivityState.Paused }
    /** The earliest time a slowed row carries on, for the summary line. */
    val slowedUntil: Long? get() = (gettingNow + upNext).mapNotNull { (it.state as? ActivityState.Slowed)?.untilMs }.minOrNull()
    val waiting: Int get() = upNext.size

    companion object {
        val EMPTY = DownloadActivity()
        private const val DAY_MS = 24 * 60 * 60_000L
        private val NOT_FOUND_ANYWHERE = setOf(DownloadReason.Problem.NOT_FOUND, DownloadReason.Problem.NOTHING_ANYWHERE)
        private val YOUTUBE_CAN_REPLACE = setOf(DownloadJobKind.AUTO, DownloadJobKind.LOSSLESS)

        /** Album states that no longer show (nothing asked, or finished cleanly and kept by the album page). */
        private val HIDDEN_ALBUMS = setOf(AlbumBatchState.READY, AlbumBatchState.COMPLETED)

        /**
         * Builds the groups from every engine's state.
         *
         * [jobs] and [groups] are the download queue, [live] its songs in flight;
         * [albums] the album queue; [others] whatever else publishes a transfer
         * (Discover, the older screens) through the download mirror, the queue's
         * and the albums' own entries already left out. [dayStart] is the start
         * of today: done rows older than that are not shown.
         */
        fun build(
            jobs: List<DownloadJob>,
            groups: List<DownloadGroupEntity>,
            live: Map<Long, SongDownloader.Step>,
            albums: List<AlbumBatch>,
            others: List<ActiveDownload>,
            now: Long,
            dayStart: Long,
        ): DownloadActivity {
            val needsYou = mutableListOf<ActivityItem>()
            val getting = mutableListOf<ActivityItem>()
            val upNext = mutableListOf<ActivityItem>()
            val failed = mutableListOf<ActivityItem>()
            val done = mutableListOf<ActivityItem>()

            fun place(item: ActivityItem) {
                when (item.state) {
                    is ActivityState.NeedsCheck, ActivityState.SoulseekOffline, is ActivityState.OnlyLossy -> needsYou += item
                    is ActivityState.Getting, is ActivityState.GroupGetting, ActivityState.Finding -> getting += item
                    // A slowed song that had started, or a group part way in, is still "getting" (Figma: Slowed).
                    is ActivityState.Slowed -> if (item.fraction != null || item.action == ActivityAction.PAUSE) getting += item else upNext += item
                    ActivityState.Waiting, ActivityState.Offline, ActivityState.Paused -> upNext += item
                    is ActivityState.Failed, is ActivityState.Partial -> failed += item
                    is ActivityState.Added, ActivityState.Owned -> if (item.updatedAt >= dayStart) done += item
                }
            }

            jobs.filter { it.groupId == null }.mapNotNull { songItem(it, live[it.id], now) }.forEach(::place)
            val byGroup = jobs.filter { it.groupId != null }.groupBy { it.groupId }
            groups.mapNotNull { groupItem(it, byGroup[it.id].orEmpty(), live, now) }.forEach(::place)
            albums.filter { it.state !in HIDDEN_ALBUMS }.map(::albumItem).forEach(::place)
            others.map(::otherItem).forEach(::place)

            val waitingRows = needsYou + getting + upNext
            val notices = buildList {
                waitingRows.mapNotNull { it.state as? ActivityState.NeedsCheck }
                    .distinctBy { it.provider?.lowercase() }
                    .forEach { add(ActivityNotice.Check(it.provider, it.page)) }
                waitingRows.mapNotNull { it.state as? ActivityState.Slowed }
                    .groupBy { it.provider?.lowercase() }
                    .forEach { (_, slowed) -> add(ActivityNotice.Slowed(slowed.first().provider, slowed.minOf { it.untilMs })) }
                if (failed.any { (it.state as? ActivityState.Failed)?.problem == DownloadReason.Problem.FOLDER_LOST }) {
                    add(ActivityNotice.FolderLost)
                }
            }
            return DownloadActivity(
                needsYou = needsYou,
                gettingNow = getting,
                upNext = upNext,
                didntWork = failed.sortedByDescending { it.updatedAt },
                doneToday = done.sortedByDescending { it.updatedAt },
                notices = notices,
                addedLately = jobs.count { it.state == DownloadJobState.DONE && it.updatedAt >= now - DAY_MS * 30 },
                failedLately = jobs.count { it.state == DownloadJobState.FAILED && it.updatedAt >= now - DAY_MS * 7 },
            )
        }

        private fun songItem(job: DownloadJob, step: SongDownloader.Step?, now: Long): ActivityItem? {
            val base = ActivityItem(
                key = "job:${job.id}",
                kind = ActivityKind.SONG,
                title = job.title.ifBlank { "Track" },
                subtitle = null,
                artworkUrl = job.track.thumbnailUrl,
                state = ActivityState.Waiting,
                target = ActivityTarget(jobId = job.id, songId = job.resultSongId),
                updatedAt = job.updatedAt,
            )
            return when (job.state) {
                DownloadJobState.QUEUED -> when {
                    job.reason == DownloadWaits.OFFLINE -> base.copy(state = ActivityState.Offline, action = ActivityAction.CANCEL)
                    job.notBefore > now -> base.copy(
                        state = ActivityState.Slowed(job.provider, job.notBefore),
                        // Tried and asked to wait: it was being fetched, so it stays among what is getting, with Pause.
                        action = if (job.reason == DownloadWaits.SLOWED) ActivityAction.PAUSE else ActivityAction.CANCEL,
                    )
                    else -> base.copy(state = ActivityState.Waiting, action = ActivityAction.CANCEL)
                }
                DownloadJobState.RUNNING -> {
                    val shown = QueueBanner.active(job, step)
                    val percent = shown.fraction?.let { (it * 100).toInt().coerceIn(0, 100) }
                    val state = if (step == null) ActivityState.Finding
                        else ActivityState.Getting(percent, shown.source.takeIf { it == "Soulseek" || it == "YouTube" })
                    base.copy(state = state, fraction = shown.fraction ?: 0f, action = ActivityAction.PAUSE)
                }
                DownloadJobState.NEEDS_YOU -> when (job.reason) {
                    DownloadWaits.SOULSEEK_OFFLINE -> base.copy(state = ActivityState.SoulseekOffline, action = ActivityAction.CONNECT_SOULSEEK)
                    DownloadWaits.ONLY_LOSSY -> base.copy(state = ActivityState.OnlyLossy(job.message?.toIntOrNull()), action = ActivityAction.GET_ANYWAY)
                    else -> base.copy(state = ActivityState.NeedsCheck(job.provider, job.message), action = ActivityAction.CHECK)
                }
                DownloadJobState.PAUSED -> base.copy(state = ActivityState.Paused, action = ActivityAction.RESUME)
                DownloadJobState.DONE -> base.copy(
                    state = ActivityState.Added(lower = job.message?.takeIf { job.reason == DownloadWaits.ADDED_LOWER }?.substringBefore('/')),
                    action = if (job.resultSongId != null) ActivityAction.PLAY else ActivityAction.NONE,
                )
                DownloadJobState.OWNED -> base.copy(
                    state = ActivityState.Owned,
                    action = if (job.resultSongId != null) ActivityAction.PLAY else ActivityAction.NONE,
                )
                DownloadJobState.FAILED -> {
                    val problem = problemOf(job.reason)
                    // Nowhere in lossless: YouTube is offered, never chosen (R3, R11).
                    val offerYouTube = problem in NOT_FOUND_ANYWHERE && job.kind in YOUTUBE_CAN_REPLACE
                    base.copy(state = ActivityState.Failed(problem), action = if (offerYouTube) ActivityAction.TRY_YOUTUBE else ActivityAction.RETRY)
                }
                DownloadJobState.CANCELLED -> null
            }
        }

        private fun groupItem(
            group: DownloadGroupEntity,
            jobs: List<DownloadJob>,
            live: Map<Long, SongDownloader.Step>,
            now: Long,
        ): ActivityItem? {
            if (group.state == DownloadQueueRunner.GROUP_CANCELLED || jobs.isEmpty()) return null
            val total = jobs.size
            val finished = jobs.count { it.state.finished }
            val running = jobs.firstOrNull { it.state == DownloadJobState.RUNNING }
            val check = jobs.firstOrNull { it.state == DownloadJobState.NEEDS_YOU }
            val base = ActivityItem(
                key = "group:${group.id}",
                kind = ActivityKind.PLAYLIST,
                title = group.title.ifBlank { "Spotify playlist" },
                subtitle = "Spotify",
                state = ActivityState.Waiting,
                target = ActivityTarget(groupId = group.id, playlistId = group.resultPlaylistId),
                updatedAt = maxOf(group.updatedAt, jobs.maxOf { it.updatedAt }),
            )
            if (group.state == DownloadQueueRunner.GROUP_DONE || finished == total) {
                val added = jobs.count { it.state == DownloadJobState.DONE || it.state == DownloadJobState.OWNED }
                return if (added == total) {
                    base.copy(state = ActivityState.Added(), action = if (group.resultPlaylistId != null) ActivityAction.OPEN else ActivityAction.NONE)
                } else {
                    base.copy(state = ActivityState.Partial(added, total), action = ActivityAction.RETRY)
                }
            }
            return when {
                running != null -> {
                    val step = live[running.id]
                    val song = (finished + 1).coerceAtMost(total)
                    val within = step?.let { QueueBanner.active(running, it).fraction } ?: 0f
                    base.copy(
                        state = ActivityState.GroupGetting(song, total),
                        fraction = ((finished + within) / total).coerceIn(0f, 1f),
                        action = ActivityAction.CANCEL,
                    )
                }
                check != null && check.reason != DownloadWaits.SOULSEEK_OFFLINE ->
                    base.copy(state = ActivityState.NeedsCheck(check.provider, check.message), action = ActivityAction.CHECK)
                check != null -> base.copy(state = ActivityState.SoulseekOffline, action = ActivityAction.CONNECT_SOULSEEK)
                jobs.any { it.state == DownloadJobState.QUEUED && it.reason == DownloadWaits.OFFLINE } ->
                    base.copy(state = ActivityState.Offline, songs = total - finished, action = ActivityAction.CANCEL)
                jobs.filter { it.state == DownloadJobState.QUEUED }.let { q -> q.isNotEmpty() && q.all { it.notBefore > now } } ->
                    jobs.filter { it.state == DownloadJobState.QUEUED }.minBy { it.notBefore }.let {
                        base.copy(state = ActivityState.Slowed(it.provider, it.notBefore), songs = total - finished, action = ActivityAction.CANCEL)
                    }
                jobs.none { it.state == DownloadJobState.QUEUED } && jobs.any { it.state == DownloadJobState.PAUSED } ->
                    base.copy(state = ActivityState.Paused, songs = total - finished, action = ActivityAction.RESUME)
                else -> base.copy(state = ActivityState.Waiting, songs = total - finished, action = ActivityAction.CANCEL)
            }
        }

        private fun albumItem(album: AlbumBatch): ActivityItem {
            val base = ActivityItem(
                key = "album:${album.albumId}",
                kind = ActivityKind.ALBUM,
                title = album.title,
                subtitle = album.artist.takeIf(String::isNotBlank),
                artworkUrl = album.coverUrl.takeIf(String::isNotBlank),
                state = ActivityState.Waiting,
                target = ActivityTarget(albumId = album.albumId),
            )
            return when (album.state) {
                AlbumBatchState.DOWNLOADING, AlbumBatchState.INDEXING -> base.copy(
                    state = ActivityState.GroupGetting((album.completed + 1).coerceAtMost(album.total), album.total),
                    fraction = album.fraction,
                    action = ActivityAction.PAUSE,
                )
                AlbumBatchState.QUEUED -> base.copy(state = ActivityState.Waiting, songs = album.total - album.completed, action = ActivityAction.CANCEL)
                AlbumBatchState.PAUSED -> base.copy(state = ActivityState.Paused, songs = album.total - album.completed, action = ActivityAction.RESUME)
                AlbumBatchState.PARTIAL -> base.copy(state = ActivityState.Partial(album.completed, album.total), action = ActivityAction.RETRY)
                AlbumBatchState.FAILED -> base.copy(state = ActivityState.Failed(DownloadReason.Problem.OTHER), action = ActivityAction.RETRY)
                AlbumBatchState.READY, AlbumBatchState.COMPLETED -> base.copy(state = ActivityState.Added(), action = ActivityAction.OPEN)
            }
        }

        private fun otherItem(download: ActiveDownload): ActivityItem {
            val discover = download.origin == ActiveDownload.ORIGIN_DISCOVER
            val percent = download.fraction?.let { (it * 100).toInt().coerceIn(0, 100) }
            return ActivityItem(
                key = "other:${download.origin}:${download.title}",
                kind = if (discover) ActivityKind.DISCOVER else ActivityKind.SONG,
                title = download.title,
                subtitle = if (discover) "Discover" else null,
                state = if (download.of > 0) ActivityState.GroupGetting(download.index.coerceIn(1, download.of), download.of)
                    else ActivityState.Getting(percent, download.source.takeIf { it == "Soulseek" || it == "YouTube" }),
                fraction = if (download.of > 0) ((download.index - 1 + (download.fraction ?: 0f)) / download.of).coerceIn(0f, 1f)
                    else download.fraction ?: 0f,
            )
        }

        private fun problemOf(reason: String?): DownloadReason.Problem =
            DownloadReason.Problem.entries.firstOrNull { it.name == reason } ?: DownloadReason.Problem.OTHER
    }
}
