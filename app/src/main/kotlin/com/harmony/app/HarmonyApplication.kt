package com.harmony.app

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.harmony.domain.shuffle.SmartQueueManager
import com.harmony.sync.analysis.LibraryAutoUpdater
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class HarmonyApplication : Application(), Configuration.Provider, coil.ImageLoaderFactory {

    /**
     * Artwork loader policy for large libraries:
     *  - allowRgb565: halves per-bitmap memory for opaque thumbnails while
     *    keeping hardware bitmaps and alpha support intact.
     *  - 24 MB memory cache, about 300 list covers: enough to scroll back without
     *    reloading. A share of the heap kept 600+ covers (66 MB, measured).
     *  - Small disk cache: sources are LOCAL files already (ArtworkCache),
     *    so the disk layer only holds downsampled variants.
     */
    override fun newImageLoader(): coil.ImageLoader =
        coil.ImageLoader.Builder(this)
            .allowRgb565(true)
            .memoryCache {
                coil.memory.MemoryCache.Builder(this)
                    .maxSizeBytes(ARTWORK_MEMORY_BYTES)
                    .build()
            }
            .diskCache {
                coil.disk.DiskCache.Builder()
                    .directory(cacheDir.resolve("artwork_coil"))
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .build()

    /** Out of sight, no cover is needed: Coil itself keeps them all at UI_HIDDEN, while music may play for hours. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) coil.Coil.imageLoader(this).memoryCache?.clear()
    }


    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var libraryAutoUpdater: LibraryAutoUpdater
    @Inject lateinit var smartQueueManager: SmartQueueManager
    @Inject lateinit var settingsApplier: SettingsApplier
    @Inject lateinit var connectShuffleBridge: ConnectShuffleBridge
    @Inject lateinit var connectQueueBridge: ConnectQueueBridge
    @Inject lateinit var phoneLink: com.harmony.playback.service.connect.PhoneLink

    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, error ->
                Log.e(TAG, "Unhandled coroutine exception in appScope", error)
                com.harmony.core.common.crash.DiagnosticsLog.error("APP", "unhandled coroutine error", error)
            },
    )

    private fun versionLabel(): String = runCatching {
        val info = packageManager.getPackageInfo(packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    }.getOrDefault("unknown")

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

   override fun onCreate() {
        super.onCreate()
        // Crashes and caught errors go to a log the listener can open, copy and share
        // (Settings › Diagnostics log): Logcat is out of reach without a computer.
        com.harmony.core.common.crash.DiagnosticsLog.install(filesDir, versionLabel())
        if (!androidx.work.WorkManager.isInitialized()) {
            androidx.work.WorkManager.initialize(this, workManagerConfiguration)
        }

        // Kicks off: periodic maintenance + immediate scan/analyze + change watching.
        // Runtime permission gating happens in MainActivity (Phase 8); until
        // granted, MediaStore queries legally return empty and the first real
        // scan happens right after the grant fires the content observer.
        libraryAutoUpdater.start()
        smartQueueManager.start(appScope)
        settingsApplier.start(appScope)
        connectShuffleBridge.start(appScope)
        connectQueueBridge.start(appScope)
        // The phone link: a paired computer shows what plays here, and steers it.
        phoneLink.start(appScope)
    }

    private companion object {
        const val TAG = "HarmonyApp"
        const val ARTWORK_MEMORY_BYTES = 24 * 1024 * 1024
    }
}
