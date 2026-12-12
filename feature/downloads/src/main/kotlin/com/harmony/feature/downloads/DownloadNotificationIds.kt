package com.harmony.feature.downloads

/**
 * Every notification id the download workers post, in one place: two workers
 * sharing an id replace each other's notification (and foreground service).
 */
internal object DownloadNotificationIds {
    const val ALBUM = 7_846
    const val QUEUE = 7_847
    const val DISCOVERY = 7_848
    const val TRANSFER = 7_901

    /** Transfer results take ids from here up, one per offer. */
    const val TRANSFER_RESULT_BASE = 80_000
    const val TRANSFER_RESULT_SPAN = 0x10000

    fun transferResult(offerId: String): Int = TRANSFER_RESULT_BASE + (offerId.hashCode() and (TRANSFER_RESULT_SPAN - 1))

    val fixed: List<Int> = listOf(ALBUM, QUEUE, DISCOVERY, TRANSFER)
}
