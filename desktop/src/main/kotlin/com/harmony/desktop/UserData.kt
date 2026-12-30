package com.harmony.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A tag (Figma "Tags"): a name, a colour, and what carries it. */
data class TagDef(
    val name: String,
    val color: Int,
    val albums: Set<String> = emptySet(),
    val tracks: Set<String> = emptySet(),
    val artists: Set<String> = emptySet(),
    val created: Long = System.currentTimeMillis(),
) {
    val size: Int get() = albums.size + tracks.size + artists.size
}

/** A playlist: songs by their files, in order. */
data class Playlist(val name: String, val tracks: List<String> = emptyList(), val created: Long = System.currentTimeMillis())

/** A saved view (Figma "Bookmarks"): the page, its Focus and sort, under a name. */
data class Bookmark(val name: String, val page: String, val detail: String, val query: String = "")

/**
 * What the Rich screens remember that isn't sound or library: tags, bookmarks,
 * the play actions, browsing choices, volume limits, the output's setup and
 * Sound studio's switches. Kept in user.json next to settings.json.
 */
data class UserData(
    val tags: List<TagDef> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val prefs: Map<String, String> = emptyMap(),
    val playlists: List<Playlist> = emptyList(),
) {
    fun pref(key: String, default: String): String = prefs[key] ?: default
    fun flag(key: String, default: Boolean): Boolean = prefs[key]?.toBooleanStrictOrNull() ?: default
    fun int(key: String, default: Int): Int = prefs[key]?.toIntOrNull() ?: default

    fun toJson(): String = JSONObject()
        .put("tags", JSONArray(tags.map { t ->
            JSONObject().put("name", t.name).put("color", t.color).put("created", t.created)
                .put("albums", JSONArray(t.albums.toList())).put("tracks", JSONArray(t.tracks.toList())).put("artists", JSONArray(t.artists.toList()))
        }))
        .put("bookmarks", JSONArray(bookmarks.map { JSONObject().put("name", it.name).put("page", it.page).put("detail", it.detail).put("query", it.query) }))
        .put("prefs", JSONObject(prefs))
        .put("playlists", JSONArray(playlists.map { JSONObject().put("name", it.name).put("created", it.created).put("tracks", JSONArray(it.tracks)) }))
        .toString(1)

    companion object {
        private fun JSONArray?.strings(): Set<String> = this?.let { a -> List(a.length()) { a.getString(it) }.toSet() } ?: emptySet()

        /** Null when [json] can't be read. */
        fun fromJson(json: String): UserData? = runCatching {
            val o = JSONObject(json)
            val tags = o.optJSONArray("tags")?.let { a ->
                List(a.length()) { i ->
                    val t = a.getJSONObject(i)
                    TagDef(t.getString("name"), t.optInt("color"), t.optJSONArray("albums").strings(), t.optJSONArray("tracks").strings(), t.optJSONArray("artists").strings(), t.optLong("created"))
                }
            } ?: emptyList()
            val bookmarks = o.optJSONArray("bookmarks")?.let { a ->
                List(a.length()) { i -> a.getJSONObject(i).let { Bookmark(it.getString("name"), it.optString("page"), it.optString("detail"), it.optString("query")) } }
            } ?: emptyList()
            val p = o.optJSONObject("prefs")
            val playlists = o.optJSONArray("playlists")?.let { a ->
                List(a.length()) { i -> a.getJSONObject(i).let { pl -> Playlist(pl.getString("name"), pl.optJSONArray("tracks")?.let { t -> List(t.length()) { t.getString(it) } } ?: emptyList(), pl.optLong("created")) } }
            } ?: emptyList()
            UserData(tags, bookmarks, p?.keys()?.asSequence()?.associateWith { p.getString(it) } ?: emptyMap(), playlists)
        }.getOrNull()
    }
}

/** Holds [UserData] and writes it back, in the background, on every change; [file] null keeps it in memory (tests). */
class UserStore(private val file: File? = null, initial: UserData? = null) {
    private val saved = file?.let { LateFile(it) }
    private val _data = MutableStateFlow(initial ?: load() ?: UserData())
    val data: StateFlow<UserData> = _data.asStateFlow()
    val current: UserData get() = _data.value

    private fun load(): UserData? {
        val f = file?.takeIf { it.exists() } ?: return null
        return runCatching { UserData.fromJson(f.readText()) }.getOrNull() ?: run { f.setAsideDamaged(); null }
    }

    @Synchronized
    fun update(change: (UserData) -> UserData) {
        val next = change(_data.value)
        _data.value = next
        saved?.save(next::toJson)
    }

    /** Writes what's pending now (the app is closing). */
    fun flush() = saved?.flush()

    fun setPref(key: String, value: Any) = update { it.copy(prefs = it.prefs + (key to value.toString())) }

    fun toggleTag(name: String, album: String? = null, track: String? = null, artist: String? = null) = update { d ->
        d.copy(tags = d.tags.map { t ->
            if (t.name != name) t else t.copy(
                albums = album?.let { if (it in t.albums) t.albums - it else t.albums + it } ?: t.albums,
                tracks = track?.let { if (it in t.tracks) t.tracks - it else t.tracks + it } ?: t.tracks,
                artists = artist?.let { if (it in t.artists) t.artists - it else t.artists + it } ?: t.artists,
            )
        })
    }

    /** Adds [paths] to the playlist [name], making it if it's new. */
    fun addToPlaylist(name: String, paths: List<String>) = update { d ->
        val existing = d.playlists.firstOrNull { it.name.equals(name, true) }
        if (existing == null) d.copy(playlists = d.playlists + Playlist(name.trim(), paths.distinct()))
        else d.copy(playlists = d.playlists.map { if (it === existing) it.copy(tracks = (it.tracks + paths).distinct()) else it })
    }

    fun addTag(name: String): Boolean {
        if (name.isBlank() || current.tags.any { it.name.equals(name, ignoreCase = true) }) return false
        update { it.copy(tags = it.tags + TagDef(name.trim(), it.tags.size % 8)) }
        return true
    }
}
