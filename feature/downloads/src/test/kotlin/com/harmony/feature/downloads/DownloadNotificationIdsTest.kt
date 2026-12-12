package com.harmony.feature.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DownloadNotificationIdsTest {
    @Test
    fun everyWorkerHasItsOwnNotification() {
        val ids = DownloadNotificationIds.fixed
        assertEquals("two download workers share a notification id", ids.size, ids.toSet().size)
    }

    @Test
    fun transferResultsNeverTakeAWorkersId() {
        val results = DownloadNotificationIds.TRANSFER_RESULT_BASE until
            DownloadNotificationIds.TRANSFER_RESULT_BASE + DownloadNotificationIds.TRANSFER_RESULT_SPAN
        DownloadNotificationIds.fixed.forEach { assertFalse("$it is inside the transfer result range", it in results) }
        listOf("", "offer-1", "x".repeat(200), "Ω").forEach { offer ->
            val id = DownloadNotificationIds.transferResult(offer)
            assertFalse(id in DownloadNotificationIds.fixed)
            assert(id in results)
        }
    }
}
