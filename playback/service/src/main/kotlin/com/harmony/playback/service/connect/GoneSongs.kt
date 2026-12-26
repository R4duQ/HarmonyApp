package com.harmony.playback.service.connect

import java.util.concurrent.ConcurrentHashMap

/**
 * Songs a computer asked for whose file this phone no longer has. When the
 * computer reports one as broken the phone goes on to the next, once per song
 * until something plays again: a repeating queue with nothing left in it stops.
 */
internal class GoneSongs {
    private val gone = ConcurrentHashMap.newKeySet<String>()
    private val skipped = ConcurrentHashMap.newKeySet<String>()

    fun missing(id: String) { gone += id }
    fun found(id: String) { gone -= id }
    fun played() = skipped.clear()
    fun skip(id: String): Boolean = id in gone && skipped.add(id)
}
