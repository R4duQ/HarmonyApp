package com.harmony.playback.service.connect

import com.harmony.core.remote.Connect
import com.harmony.core.remote.PcInfo
import com.harmony.domain.playback.ConnectComputer
import java.util.Locale

/**
 * The computers Play on lists: one row per way to reach each, so a computer on the
 * USB cable and on the Wi-Fi is two separate choices (the cable first). A paired
 * computer that did not answer stays listed once, not nearby.
 */
internal object ConnectChoices {
    fun of(paired: List<ConnectComputer>, found: List<PcInfo>): List<ConnectComputer> {
        val routes = found.groupBy { it.id }
        val pairedIds = paired.map { it.id }.toSet()
        val rows = paired.flatMap { pc ->
            routes[pc.id]?.map { pc.copy(name = it.name, host = it.host, port = it.port, nearby = true) }
                ?: listOf(pc.copy(nearby = false))
        } + found.filter { it.id !in pairedIds }.map { ConnectComputer(it.id, it.name, it.host, it.port, paired = false, nearby = true) }
        return rows.sortedWith(
            compareByDescending<ConnectComputer> { it.nearby }
                .thenBy { it.name.lowercase(Locale.ROOT) }
                .thenBy { it.host != Connect.USB_HOST },
        )
    }
}
