package com.harmony.feature.downloads.album

import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.get.GetChoice
import com.harmony.feature.downloads.get.GetSource

/**
 * The album page's address: which album, and what Get options on Add already
 * chose. In the address rather than in memory, so it survives Android closing
 * the app behind the listener.
 */
object AlbumPageRoute {
    const val ID = "discoverId"
    private const val CHOOSE = "choose"
    private const val FORMAT = "format"
    private const val SOURCE = "source"
    private const val WIFI = "wifi"

    const val PATTERN = "album_download/{$ID}?$CHOOSE={$CHOOSE}&$FORMAT={$FORMAT}&$SOURCE={$SOURCE}&$WIFI={$WIFI}"
    val OPTIONAL = listOf(CHOOSE, FORMAT, SOURCE, WIFI)

    /** [encodedId] goes in as it is: encode it first. */
    fun of(encodedId: String, choosing: Boolean = false, choice: GetChoice? = null): String {
        val query = listOfNotNull(
            if (choosing) "$CHOOSE=true" else null,
            choice?.format?.let { "$FORMAT=${it.name}" },
            choice?.let { "$SOURCE=${it.source.name}" },
            choice?.let { "$WIFI=${it.wifiOnly}" },
        )
        return "album_download/$encodedId" + if (query.isEmpty()) "" else query.joinToString("&", prefix = "?")
    }

    fun choosing(arg: (String) -> String?): Boolean = arg(CHOOSE) == "true"

    /** Null when the address carries none: Settings › Adding music decides. */
    fun choice(arg: (String) -> String?): GetChoice? {
        val source = GetSource.entries.firstOrNull { it.name == arg(SOURCE) } ?: return null
        return GetChoice(
            format = SpotiFlacOutputFormat.entries.firstOrNull { it.name == arg(FORMAT) },
            source = source,
            wifiOnly = arg(WIFI) == "true",
        )
    }
}
