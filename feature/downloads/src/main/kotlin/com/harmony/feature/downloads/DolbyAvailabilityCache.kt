package com.harmony.feature.downloads

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Remembers which recordings were already confirmed to have (or not have) a
 * Dolby Atmos version, so Get music can mark them right in the search results
 * before the listener taps Download.
 *
 * Keying rules (prevents stereo/Atmos or original/remix collisions):
 *  - Whenever a recording has an ISRC or an exact Tidal track id, ONLY those
 *    recording-level keys are read and written.
 *  - The fallback `artist|title` key is used ONLY when a track has neither an
 *    ISRC nor a Tidal id.
 *
 * Only definitive answers are stored: a successful Atmos download or a search
 * result carrying Atmos metadata -> AVAILABLE; an explicit `no_atmos_version`
 * or `no_dolby_version` response -> UNAVAILABLE (never transient timeouts,
 * busy servers or rate limits). Entries expire after [TTL_MS] and are pruned
 * automatically off the main thread.
 */
@Singleton
class DolbyAvailabilityCache @Inject constructor(
    @ApplicationContext context: Context,
) {
    enum class Status { AVAILABLE, UNAVAILABLE }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val prunedThisProcess = AtomicBoolean(false)

    /** Call on Dispatchers.IO. */
    fun statusFor(
        isrc: String?,
        tidalId: String?,
        artist: String,
        title: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Status? {
        pruneExpiredIfNeeded(nowMs)
        for (key in keysFor(isrc, tidalId, artist, title)) {
            val raw = prefs.getString(key, null) ?: continue
            val parsed = parseEntry(raw, nowMs)
            if (parsed != null) return parsed
            prefs.edit().remove(key).apply()
        }
        return null
    }

    /** Call on Dispatchers.IO. */
    fun markAvailable(
        isrc: String?,
        tidalId: String?,
        artist: String,
        title: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        save(Status.AVAILABLE, isrc, tidalId, artist, title, nowMs)
    }

    /** Call on Dispatchers.IO. */
    fun markUnavailable(
        isrc: String?,
        tidalId: String?,
        artist: String,
        title: String,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        save(Status.UNAVAILABLE, isrc, tidalId, artist, title, nowMs)
    }

    /** Removes expired entries once per process; call on Dispatchers.IO. */
    fun pruneExpiredIfNeeded(nowMs: Long = System.currentTimeMillis()) {
        if (!prunedThisProcess.compareAndSet(false, true)) return
        val all = prefs.all
        if (all.isEmpty()) return
        val expired = all.entries.mapNotNull { (key, value) ->
            val raw = value as? String
            if (raw == null || parseEntry(raw, nowMs) == null) key else null
        }
        if (expired.isNotEmpty()) {
            val editor = prefs.edit()
            for (key in expired) editor.remove(key)
            editor.apply()
        }
    }

    private fun save(status: Status, isrc: String?, tidalId: String?, artist: String, title: String, nowMs: Long) {
        val keys = keysFor(isrc, tidalId, artist, title)
        if (keys.isEmpty()) return
        val payload = JSONObject().put("s", status.name).put("t", nowMs).toString()
        val editor = prefs.edit()
        for (key in keys) editor.putString(key, payload)
        editor.apply()
    }

    private fun parseEntry(raw: String, nowMs: Long): Status? = runCatching {
        val node = JSONObject(raw)
        val ts = node.optLong("t", 0L)
        if (ts <= 0L || nowMs - ts > TTL_MS) return@runCatching null
        Status.valueOf(node.getString("s"))
    }.getOrNull()

    private fun keysFor(isrc: String?, tidalId: String?, artist: String, title: String): List<String> {
        val strong = buildList {
            isrc?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length >= 10 }?.let { add("isrc:$it") }
            tidalId?.trim()?.takeIf { it.isNotBlank() }?.let { add("tidal:$it") }
        }
        if (strong.isNotEmpty()) return strong
        val normArtist = SearchScoring.normalize(artist)
        val normTitle = SearchScoring.normalize(title)
        return if (normArtist.isNotBlank() && normTitle.isNotBlank()) {
            listOf("track:$normArtist|$normTitle")
        } else {
            emptyList()
        }
    }

    private companion object {
        const val PREFS_NAME = "harmony_dolby_availability"
        const val TTL_MS = 14L * 24L * 60L * 60L * 1_000L
    }
}
