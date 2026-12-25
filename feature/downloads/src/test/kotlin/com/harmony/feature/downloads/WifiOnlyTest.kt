package com.harmony.feature.downloads

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import com.harmony.domain.library.repository.AlbumJourney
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

    @Test fun anAlbumKeepsItsOwnWifiChoiceWhenItContinues() {
        prefs.edit().clear().commit()
        val wifi = WifiOnly(prefs)
        val own = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences(AlbumWifi.PREFERENCES, Context.MODE_PRIVATE)
        own.edit().clear().commit()
        val albums = AlbumWifi(own, wifi.on)
        fun album(id: String, queuedAt: Long) = AlbumJourney(id, id, "", "", "", emptyList(), queuedAt = queuedAt)

        // Never asked: the setting decides.
        assertFalse(albums.of("old"))
        wifi.set(true)
        assertTrue(albums.of("old"))
        // Asked for on any network, though the setting says Wi-Fi; and the other way round.
        albums.set("a", false)
        albums.set("b", true)
        assertFalse(albums.of("a"))
        // The job takes the choice of the album it runs: the oldest one queued.
        assertFalse(albums.next(listOf(album("b", 20), album("a", 10))))
        assertTrue(albums.next(listOf(album("b", 20), album("a", 0))))
        assertTrue(albums.next(emptyList()))
    }
}
