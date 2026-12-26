package com.harmony.sync.analysis

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.harmony.domain.analysis.repository.AnalysisTrigger
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * All enqueue policy in one place.
 *
 * Unique-work names mean triggers coordinate cleanly: bursts of content-change
 * events are debounced upstream by [LibraryAutoUpdater], and a change arriving
 * while a run is already active queues one follow-up run (APPEND_OR_REPLACE)
 * so new or deleted files aren't missed until the next periodic scan. The
 * periodic safety net never doubles up (KEEP).
 */
@Singleton
class AnalysisScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) : AnalysisTrigger {

    /** True = user chose "analyze only while charging" (Phase 8 settings). */
    @Volatile
    var chargingOnly: Boolean = false

    private fun constraints(): Constraints = Constraints.Builder()
        .setRequiresBatteryNotLow(true)
        .setRequiresCharging(chargingOnly)
        .build()

    /** Immediate run: app start, content change, or user-tapped "Scan now". */
    override fun scheduleNow() {
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NOW,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<LibraryMaintenanceWorker>()
                .setConstraints(constraints())
                .build(),
        )
    }

    /** Re-enqueue the periodic job with current constraints (charging toggle changed). */
    fun reschedulePeriodic() {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_PERIODIC,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<LibraryMaintenanceWorker>(1, TimeUnit.DAYS)
                .setConstraints(constraints())
                .build(),
        )
    }

    /** Daily safety net for anything the observers missed (e.g. changes while dead). */
    fun schedulePeriodic() {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<LibraryMaintenanceWorker>(1, TimeUnit.DAYS)
                .setConstraints(constraints())
                .build(),
        )
    }

    private companion object {
        const val WORK_NOW = "harmony_maintenance_now"
        const val WORK_PERIODIC = "harmony_maintenance_periodic"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SyncAnalysisModule {
    @Binds
    @Singleton
    abstract fun bindAnalysisTrigger(impl: AnalysisScheduler): AnalysisTrigger
}
