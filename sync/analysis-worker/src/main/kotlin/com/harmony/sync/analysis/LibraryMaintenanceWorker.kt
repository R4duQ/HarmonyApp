package com.harmony.sync.analysis

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.harmony.domain.analysis.repository.AnalysisEvent
import com.harmony.domain.analysis.usecase.AnalyzeLibraryUseCase
import com.harmony.domain.library.model.ScanEvent
import com.harmony.domain.library.usecase.ScanLibraryUseCase
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory

/**
 * The single background job: scan first (cheap diff), then analyze whatever
 * the scan left pending (expensive, CPU-bound). Combining them means every
 * trigger path — periodic, content-change, manual — behaves identically.
 *
 * Battery behaviour comes from three layers:
 *  - WorkManager constraints (set at enqueue in [AnalysisScheduler]):
 *    requiresBatteryNotLow always; requiresCharging when the user opts in.
 *    "Pause when battery is low + resume automatically" is exactly what
 *    constraint-based stop/reschedule gives us for free.
 *  - CoroutineWorker cancellation: constraint loss cancels the coroutine;
 *    the pipeline is per-song transactional, so a cancelled run resumes at
 *    the next unanalyzed song, losing at most one song of work.
 *  - setProgress: the settings screen (Phase 8) shows live progress.
 */
@HiltWorker
class LibraryMaintenanceWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val scanLibrary: ScanLibraryUseCase,
    private val analyzeLibrary: AnalyzeLibraryUseCase,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(maintenanceDispatcher) {
        try {
            var lastScanProgressAt = 0L
            var lastScanReported = 0
            scanLibrary().collect { event ->
                if (event is ScanEvent.TrackScanned) {
                    val done = event.index + 1
                    val now = System.nanoTime()
                    if (shouldReportProgress(done, event.total, lastScanReported, lastScanProgressAt, now)) {
                        lastScanProgressAt = now
                        lastScanReported = done
                        setProgress(
                            workDataOf(
                                KEY_PHASE to PHASE_SCAN,
                                KEY_DONE to done,
                                KEY_TOTAL to event.total,
                            )
                        )
                    }
                }
            }
            var lastAnalyzeProgressAt = 0L
            var lastAnalyzeReported = 0
            analyzeLibrary().onEach { event ->
                if (event is AnalysisEvent.SongAnalyzed) {
                    val done = event.index + 1
                    val now = System.nanoTime()
                    if (shouldReportProgress(done, event.total, lastAnalyzeReported, lastAnalyzeProgressAt, now)) {
                        lastAnalyzeProgressAt = now
                        lastAnalyzeReported = done
                        setProgress(
                            workDataOf(
                                KEY_PHASE to PHASE_ANALYZE,
                                KEY_DONE to done,
                                KEY_TOTAL to event.total,
                            )
                        )
                    }
                }
            }.collect()
            Result.success()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            android.util.Log.e("HarmonyWorker", "Scan/analyze failed", e)
            // Transient by default; WorkManager backs off exponentially.
            Result.retry()
        }
    }

    private fun shouldReportProgress(
        done: Int,
        total: Int,
        lastReported: Int,
        lastReportedAtNs: Long,
        nowNs: Long,
    ): Boolean = lastReported == 0 ||
        (total > 0 && done >= total) ||
        nowNs - lastReportedAtNs >= PROGRESS_INTERVAL_NS

    private fun workDataOf(vararg pairs: Pair<String, Any>) =
        androidx.work.Data.Builder().apply {
            pairs.forEach { (k, v) ->
                when (v) {
                    is Int -> putInt(k, v)
                    is String -> putString(k, v)
                }
            }
        }.build()

    companion object {
        const val KEY_PHASE = "phase"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val PHASE_SCAN = "scan"
        const val PHASE_ANALYZE = "analyze"

        private const val PROGRESS_INTERVAL_NS = 500_000_000L

        // Dedicated background-priority thread so maintenance never demotes shared
        // Dispatchers.Default worker threads.
        private val threadFactory = ThreadFactory { runnable ->
            Thread {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                runnable.run()
            }.apply {
                name = "harmony-bg-maintenance"
                isDaemon = true
            }
        }

        private val maintenanceDispatcher: CoroutineDispatcher =
            Executors.newSingleThreadExecutor(threadFactory).asCoroutineDispatcher()
    }
}
