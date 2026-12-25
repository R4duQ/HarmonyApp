package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.ActiveDownload

/**
 * The queue's running song as the app-wide banner and activity sheet show it.
 * The queue worker publishes this itself, so the banner follows a download
 * that goes on after the Downloads screen is gone.
 */
internal object QueueBanner {
    fun active(job: DownloadJob, step: SongDownloader.Step?): ActiveDownload {
        val peerStep = step is SongDownloader.Step.PreparingPeers || step is SongDownloader.Step.TryingPeer ||
            step is SongDownloader.Step.PeerFailed || step is SongDownloader.Step.WaitingForPeer ||
            step is SongDownloader.Step.SavingPeerFile
        val source = when {
            peerStep || job.kind == DownloadJobKind.SOULSEEK -> "Soulseek"
            job.kind == DownloadJobKind.YOUTUBE -> "YouTube"
            job.kind == DownloadJobKind.DIRECT_FLAC -> "File"
            else -> "SpotiFLAC"
        }
        val (detail, fraction) = when (step) {
            null -> "Starting…" to null
            is SongDownloader.Step.Engine -> (step.progress.detail?.takeIf(String::isNotBlank) ?: step.progress.stage.label) to step.progress.fraction
            is SongDownloader.Step.Validating -> "Checking the file…" to null
            is SongDownloader.Step.Importing -> "Saving to your library…" to null
            is SongDownloader.Step.PreparingPeers -> "Asking ${step.count} peers…" to null
            is SongDownloader.Step.TryingPeer -> "Trying peer ${step.attempt} of ${step.of}…" to null
            is SongDownloader.Step.PeerFailed -> "Trying the next peer…" to null
            is SongDownloader.Step.WaitingForPeer -> "Queue position ${step.place}" to null
            is SongDownloader.Step.SavingPeerFile -> "Saving…" to null
            SongDownloader.Step.LinkChecked -> "Downloading…" to null
            is SongDownloader.Step.Converting ->
                step.line.ifBlank { "Converting…" } to (step.percent / 100f).coerceIn(0f, 1f)
            is SongDownloader.Step.Inspecting -> "Checking ${step.displayName}…" to null
        }
        return ActiveDownload(
            title = job.title.ifBlank { "Track" }, source = source, detail = detail, fraction = fraction,
            origin = ActiveDownload.ORIGIN_QUEUE,
        )
    }
}
