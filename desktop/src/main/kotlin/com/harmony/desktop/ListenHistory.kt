package com.harmony.desktop

import com.harmony.desktop.player.Art
import com.harmony.desktop.player.NowPlaying
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * A song listened to, wherever it played: on this computer ([path]), or on a
 * phone ([phone]: through this computer with Connect, or in the phone's own
 * headphones, linked here).
 */
data class Listened(
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    /** The file, for this computer's own songs. */
    val path: String? = null,
    /** The phone it came from; null for this computer's songs. */
    val phone: String? = null,
    /** The song's id in that phone's library, when known. */
    val phoneSongId: Long? = null,
    /** The phone's cover, while the phone serves it. */
    val artUrl: String? = null,
    val at: Long,
) {
    /** The same song, played again, replaces the older entry. */
    val identity: String get() = path ?: "${phone.orEmpty()}|${title.lowercase()}|${artist.lowercase()}"
}

/**
 * What was listened to, newest first, for Search before anything is typed.
 * Kept in history.json next to the settings (no music, only the list), at
 * most [MAX] songs, written in the background a moment after each change.
 */
class ListenHistory(private val file: File = AppDirs.history, private val clock: () -> Long = System::currentTimeMillis) {
    private val _entries = MutableStateFlow(load())
    val entries: StateFlow<List<Listened>> = _entries.asStateFlow()

    private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "harmony-history").apply { isDaemon = true } }
    private var pending: ScheduledFuture<*>? = null

    /** [song] was just listened to; [at] defaults to now. */
    @Synchronized
    fun record(song: Listened) {
        val entry = song.copy(at = song.at.takeIf { it > 0 } ?: clock())
        _entries.value = (listOf(entry) + _entries.value.filter { it.identity != entry.identity }).take(MAX)
        pending?.cancel(false)
        pending = writer.schedule({ save() }, 1, TimeUnit.SECONDS)
    }

    /** Takes [song] out of the history. */
    @Synchronized
    fun remove(song: Listened) {
        _entries.value = _entries.value.filter { it.identity != song.identity }
        pending?.cancel(false)
        pending = writer.schedule({ save() }, 1, TimeUnit.SECONDS)
    }

    @Synchronized
    fun clear() {
        _entries.value = emptyList()
        pending?.cancel(false)
        pending = writer.schedule({ save() }, 0, TimeUnit.SECONDS)
    }

    /** Writes what's pending now (the app is closing). */
    @Synchronized
    fun flush() {
        if (pending?.cancel(false) == true) save()
    }

    private fun load(): List<Listened> = runCatching {
        if (!file.isFile) return emptyList()
        val a = JSONArray(file.readText())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Listened(
                title = o.optString("title"), artist = o.optString("artist"), album = o.optString("album"),
                durationMs = o.optLong("durationMs"),
                path = o.optString("path").ifEmpty { null }, phone = o.optString("phone").ifEmpty { null },
                phoneSongId = if (o.has("phoneSongId")) o.optLong("phoneSongId") else null,
                artUrl = o.optString("artUrl").ifEmpty { null }, at = o.optLong("at"),
            )
        }
    }.getOrDefault(emptyList())

    private fun save() {
        runCatching {
            val a = JSONArray()
            for (e in _entries.value) {
                a.put(
                    JSONObject().put("title", e.title).put("artist", e.artist).put("album", e.album).put("durationMs", e.durationMs)
                        .putOpt("path", e.path).putOpt("phone", e.phone).putOpt("phoneSongId", e.phoneSongId)
                        .putOpt("artUrl", e.artUrl).put("at", e.at),
                )
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(a.toString())
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        }
    }

    companion object {
        const val MAX = 200

        /** What [np] is, as a history entry (any source). */
        fun of(np: NowPlaying, at: Long = 0): Listened {
            val phone = np.fromPhone
            val id = if (phone != null) np.key.substringAfterLast(':').toLongOrNull() else null
            return Listened(
                title = np.title, artist = np.artist, album = np.album, durationMs = np.durationMs,
                path = if (phone == null) np.key else null, phone = phone, phoneSongId = id,
                artUrl = (np.art as? Art.Url)?.url, at = at,
            )
        }
    }
}
