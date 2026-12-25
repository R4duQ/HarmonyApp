package com.harmony.feature.downloads.queue

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.harmony.core.database.dao.DownloadJobDao
import com.harmony.feature.downloads.DownloadNotificationIds
import com.harmony.feature.downloads.DownloadStatusCenter
import com.harmony.feature.downloads.R
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs the download queue in the background (11-download-rules.md R8): songs
 * asked for on a screen keep downloading after the screen is gone, the app is
 * closed or the network drops. One at a time (unique work [WORK]), in a
 * foreground service of type dataSync, with one notification: how many
 * downloads, the song now, and Pause all (R14).
 *
 * No network ends the run with a retry, which WorkManager starts again once
 * the network is back. A long slow-down ends it with a later run at its time.
 */
@HiltWorker
class DownloadQueueWorker @AssistedInject internal constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val runner: DownloadQueueRunner,
    private val queue: DownloadJobRepository,
    private val starter: QueueStarter,
    private val dao: DownloadJobDao,
    private val bus: DownloadProgressBus,
    statusCenter: DownloadStatusCenter,
) : CoroutineWorker(context, parameters) {
    private val startedAt = System.currentTimeMillis()

    /** The app-wide banner, fed by the queue itself so it outlives the Downloads screen. */
    private val banner = statusCenter.forOwner()

    override suspend fun doWork(): Result {
        queue.forgetOld()
        // Android may refuse a foreground service from the background; the queue then
        // runs as plain background work for as long as Android allows, and carries on next time.
        runCatching { setForeground(foreground(applicationContext.getString(R.string.queue_notification_preparing))) }
        val running = MutableStateFlow<DownloadJob?>(null)
        val idle = try {
            coroutineScope {
                val mirror = launch {
                    // A saved, stopped or cancelled song leaves the banner until the next one starts.
                    launch {
                        bus.events.collect { event ->
                            if (event !is DownloadProgressBus.Event.Step) running.update { if (it?.id == event.jobId) null else it }
                        }
                    }
                    combine(running, bus.live) { job, live -> job?.let { QueueBanner.active(it, live[it.id]) } }
                        .distinctUntilChanged()
                        .collect(banner::publishActive)
                }
                try {
                    runner.run { job ->
                        running.value = job
                        runCatching { notify(job) }
                    }
                } finally {
                    mirror.cancel()
                }
            }
        } catch (cancelled: CancellationException) {
            // Pause all from the notification cancels this work: what was queued stays paused.
            if (stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP) withContext(NonCancellable) { queue.pauseAll() }
            throw cancelled
        } finally {
            banner.clear()
        }
        return when (idle) {
            DownloadQueueRunner.Idle.Empty -> Result.success()
            DownloadQueueRunner.Idle.Offline -> Result.retry()
            is DownloadQueueRunner.Idle.Until -> {
                starter.startAt(idle.atMs)
                Result.success()
            }
        }
    }

    /** The song that starts now, or (null) the wait for a slowed-down source. */
    private suspend fun notify(job: DownloadJob?) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val detail = when {
            job == null -> applicationContext.getString(R.string.queue_notification_waiting)
            job.track.artist.isBlank() -> job.title
            else -> "${job.title} · ${job.track.artist}"
        }
        manager.notify(DownloadNotificationIds.QUEUE, foreground(detail).notification)
    }

    private suspend fun foreground(detail: String): ForegroundInfo {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val res = applicationContext.resources
        manager.createNotificationChannel(NotificationChannel(CHANNEL, res.getString(R.string.queue_channel), NotificationManager.IMPORTANCE_LOW))
        val count = dao.jobsIn(listOf(DownloadJobState.QUEUED.name, DownloadJobState.RUNNING.name)).size.coerceAtLeast(1)
        val launch = applicationContext.packageManager.getLaunchIntentForPackage(applicationContext.packageName)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(res.getQuantityString(R.plurals.queue_notification_title, count, count))
            .setContentText(detail)
            .setOngoing(true).setOnlyAlertOnce(true).setWhen(startedAt).setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(launch?.let { PendingIntent.getActivity(applicationContext, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) })
            .addAction(android.R.drawable.ic_media_pause, res.getString(R.string.queue_pause_all), WorkManager.getInstance(applicationContext).createCancelPendingIntent(id))
            .build()
        return ForegroundInfo(DownloadNotificationIds.QUEUE, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    companion object {
        const val WORK = "harmony-downloads"
        private const val CHANNEL = "harmony_downloads"

        /** [wifiOnly]: Settings › Adding music › Only on Wi-Fi, so the run waits for an unmetered network. */
        fun request(delayMs: Long = 0, wifiOnly: Boolean = false): OneTimeWorkRequest = OneTimeWorkRequestBuilder<DownloadQueueWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresStorageNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .addTag(WORK)
            .build()
    }
}
