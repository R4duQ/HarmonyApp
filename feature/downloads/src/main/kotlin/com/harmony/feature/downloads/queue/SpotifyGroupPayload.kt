package com.harmony.feature.downloads.queue

import org.json.JSONArray
import org.json.JSONObject

/**
 * What a Spotify playlist group finishes with, saved with the group
 * (download_groups.payload): the playlist's songs in Spotify's order, each with
 * the library song it already matched, if any. The songs to download are the
 * group's jobs (itemKey = [Entry.key]); when the last one ends the playlist is
 * made from the matched songs and the downloaded ones, in this order.
 */
data class SpotifyGroupPayload(
    val playlistName: String,
    val spotifyPlaylistId: String?,
    val entries: List<Entry>,
    /** A Harmony playlist made by an earlier run of the same import, to fill again. */
    val existingPlaylistId: Long? = null,
) {
    data class Entry(val key: String, val position: Int, val songId: Long?)

    fun encode(): String = JSONObject().apply {
        put("playlistName", playlistName)
        spotifyPlaylistId?.let { put("spotifyPlaylistId", it) }
        existingPlaylistId?.let { put("existingPlaylistId", it) }
        put("entries", JSONArray().apply {
            entries.forEach { e ->
                put(JSONObject().apply {
                    put("key", e.key)
                    put("position", e.position)
                    e.songId?.let { put("songId", it) }
                })
            }
        })
    }.toString()

    /** The playlist's song ids, in order: matched ones and the songs the group got; each song once. */
    fun orderedSongIds(jobs: List<DownloadJob>): List<Long> {
        val got = jobs.filter { it.itemKey != null && it.resultSongId != null }.associate { it.itemKey!! to it.resultSongId!! }
        return entries.sortedBy { it.position }.mapNotNull { it.songId ?: got[it.key] }.distinct()
    }

    companion object {
        const val KIND = "SPOTIFY_PLAYLIST"

        fun decode(json: String?): SpotifyGroupPayload? = json?.let { raw ->
            runCatching {
                val o = JSONObject(raw)
                val array = o.optJSONArray("entries") ?: JSONArray()
                SpotifyGroupPayload(
                    playlistName = o.optString("playlistName"),
                    spotifyPlaylistId = if (o.has("spotifyPlaylistId") && !o.isNull("spotifyPlaylistId")) o.optString("spotifyPlaylistId") else null,
                    existingPlaylistId = if (o.has("existingPlaylistId") && !o.isNull("existingPlaylistId")) o.optLong("existingPlaylistId") else null,
                    entries = (0 until array.length()).mapNotNull { i ->
                        val e = array.optJSONObject(i) ?: return@mapNotNull null
                        if (!e.has("key") || e.isNull("key")) return@mapNotNull null
                        Entry(
                            key = e.optString("key"),
                            position = e.optInt("position"),
                            songId = if (e.has("songId") && !e.isNull("songId")) e.optLong("songId") else null,
                        )
                    },
                )
            }.getOrNull()
        }
    }
}
