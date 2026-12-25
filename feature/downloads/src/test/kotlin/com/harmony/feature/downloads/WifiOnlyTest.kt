package com.harmony.feature.downloads

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import com.harmony.feature.downloads.queue.DownloadQueueWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings › Adding music › Only on Wi-Fi: off on a new install, remembered, and the queue's run waits for Wi-Fi. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WifiOnlyTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences(WifiOnly.PREFERENCES, Context.MODE_PRIVATE)

    @Test fun aNewInstallDownloadsOnAnyNetwork() {
        prefs.edit().clear().commit()
        assertFalse(WifiOnly(prefs).on.value)
    }

    @Test fun turningItOnIsRememberedAndShownAtOnce() {
        prefs.edit().clear().commit()
        val wifi = WifiOnly(prefs)
        wifi.set(true)
        assertTrue(wifi.on.value)
        assertTrue(WifiOnly(prefs).on.value)
    }

    @Test fun theQueueRunWaitsForAnUnmeteredNetworkOnlyWhenAsked() {
        assertEquals(NetworkType.CONNECTED, DownloadQueueWorker.request().workSpec.constraints.requiredNetworkType)
        assertEquals(NetworkType.UNMETERED, DownloadQueueWorker.request(wifiOnly = true).workSpec.constraints.requiredNetworkType)
        assertEquals(5_000L, DownloadQueueWorker.request(5_000, wifiOnly = true).workSpec.initialDelay)
    }
}
