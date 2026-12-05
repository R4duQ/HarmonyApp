package com.harmony.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/** One day of listening: how long, and how many songs were heard through. */
data class ListeningDay(val seconds: Int = 0, val plays: Int = 0)

/**
 * How much was listened to each day (Listen, "Your listening"): the seconds
 * heard and the songs heard through, by date. Kept in listening.json; only
 * dates and counts, never what was played.
 */
class ListeningLog(private val file: File? = null, private val today: () -> LocalDate = LocalDate::now) {
    private val _days = MutableStateFlow(load())
    val days: StateFlow<Map<LocalDate, ListeningDay>> = _days.asStateFlow()
    private var unsaved = 0

    fun heard(seconds: Int) {
        val d = today()
        _days.value = _days.value + (d to (_days.value[d] ?: ListeningDay()).let { it.copy(seconds = it.seconds + seconds) })
        if (++unsaved >= 60) save()
    }

    fun played() {
        val d = today()
        _days.value = _days.value + (d to (_days.value[d] ?: ListeningDay()).let { it.copy(plays = it.plays + 1) })
        save()
    }

    fun save() {
        unsaved = 0
        val f = file ?: return
        val o = JSONObject()
        _days.value.forEach { (d, v) -> o.put(d.toString(), JSONArray(listOf(v.seconds, v.plays))) }
        runCatching { f.parentFile?.mkdirs(); f.writeText(o.toString()) }
    }

    private fun load(): Map<LocalDate, ListeningDay> = runCatching {
        val f = file?.takeIf { it.exists() } ?: return emptyMap()
        val o = JSONObject(f.readText())
        o.keys().asSequence().associate { k -> LocalDate.parse(k) to o.getJSONArray(k).let { ListeningDay(it.optInt(0), it.optInt(1)) } }
    }.getOrDefault(emptyMap())
}
