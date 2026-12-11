package com.harmony.core.remote

import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone link: the phone plays (in the headphones, on its own speaker)
 * and a paired computer shows what it plays, live, and can steer it.
 *
 * The phone starts everything, as in the rest of Connect (a computer can't
 * reach a phone on its own): while it plays near a paired computer it
 *
 *  - posts what it plays ([PhoneNowPlaying]) to [PATH_STATE] whenever that
 *    changes, and every few seconds as a heartbeat;
 *  - keeps a request open on [PATH_COMMANDS] (`?after=<seq>&wait=<ms>`), which
 *    the computer answers as soon as someone presses something there
 *    ([LinkCommand]s, numbered), or after the wait with none;
 *  - posts [PATH_END] when it stops (the computer then stops showing it).
 *
 * The shared queue rides along on the Universal Queue's own routes, in the
 * same way it does while the phone plays on the computer. A computer
 * without the link answers 404 and the phone leaves it alone.
 */
object PhoneLinkPaths {
    const val PATH_STATE = "/link/state"
    const val PATH_COMMANDS = "/link/commands"
    const val PATH_END = "/link/end"

    /** The longest the computer holds [PATH_COMMANDS] open. Under the 6 s after which a quiet phone counts as gone. */
    const val MAX_WAIT_MS = 4_000L
}

/** What the phone plays now, as it tells the computer. */
data class PhoneNowPlaying(
    val phoneName: String,
    /** The song (its url may be empty: the computer doesn't play it); null when nothing is loaded. */
    val track: RemoteTrack?,
    val positionMs: Long,
    val durationMs: Long,
    val playing: Boolean,
    val shuffle: Boolean = false,
    val repeat: RemoteRepeat = RemoteRepeat.OFF,
    /** Can previous / next do anything (a song before, a song after). */
    val hasPrevious: Boolean = true,
    val hasNext: Boolean = true,
    /** Where the computer gets the phone's library (null: not offered). */
    val library: LibraryOffer? = null,
    /** The phone's media volume (0..1), when reported. */
    val volume: Float? = null,
) {
    fun toJson(): String = JSONObject()
        .put("phone", phoneName)
        .putOpt("track", track?.toJsonObject())
        .put("positionMs", positionMs)
        .put("durationMs", durationMs)
        .put("playing", playing)
        .put("shuffle", shuffle)
        .put("repeat", repeat.name.lowercase())
        .put("hasPrevious", hasPrevious)
        .put("hasNext", hasNext)
        .putOpt("library", library?.toJsonObject())
        .apply { volume?.takeIf { it.isFinite() }?.let { put("volume", it.coerceIn(0f, 1f).toDouble()) } }
        .toString()

    companion object {
        fun fromJson(json: String): PhoneNowPlaying? = runCatching {
            val o = JSONObject(json)
            PhoneNowPlaying(
                phoneName = o.optString("phone", "Phone"),
                track = o.optJSONObject("track")?.let { RemoteTrack.fromJson(it) },
                positionMs = o.optLong("positionMs").coerceAtLeast(0),
                durationMs = o.optLong("durationMs").coerceAtLeast(0),
                playing = o.optBoolean("playing"),
                shuffle = o.optBoolean("shuffle"),
                repeat = runCatching { RemoteRepeat.valueOf(o.optString("repeat", "off").uppercase()) }.getOrDefault(RemoteRepeat.OFF),
                hasPrevious = o.optBoolean("hasPrevious", true),
                hasNext = o.optBoolean("hasNext", true),
                library = o.optJSONObject("library")?.let { LibraryOffer.fromJson(it) },
                volume = if (!o.isNull("volume")) o.optDouble("volume").takeIf { it.isFinite() }?.toFloat()?.coerceIn(0f, 1f) else null,
            )
        }.getOrNull()
    }
}

/**
 * Something done on the computer for the phone to do: its buttons, and from
 * the phone's library there: play these songs ([LinkCommand.songIds] from
 * [LinkCommand.index]), play one next, add one to the queue. A phone that
 * doesn't know an action skips it.
 */
enum class LinkAction { PLAY, PAUSE, NEXT, PREVIOUS, SEEK, SHUFFLE, REPEAT, PLAY_SONGS, PLAY_NEXT, ADD_TO_QUEUE, VOLUME }

/** One press, numbered in the order the computer took them. [positionMs] goes with [LinkAction.SEEK]. */
data class LinkCommand(
    val seq: Long,
    val action: LinkAction,
    val positionMs: Long? = null,
    /** Songs of the phone's library, by id ([LinkAction.PLAY_SONGS], [LinkAction.PLAY_NEXT], [LinkAction.ADD_TO_QUEUE]). */
    val songIds: List<Long> = emptyList(),
    /** Where in [songIds] to start ([LinkAction.PLAY_SONGS]). */
    val index: Int? = null,
    /** Target phone media volume 0..1 ([LinkAction.VOLUME]). */
    val volume: Float? = null,
) {
    fun toJsonObject(): JSONObject = JSONObject()
        .put("seq", seq)
        .put("action", action.name.lowercase())
        .putOpt("positionMs", positionMs)
        .apply { if (songIds.isNotEmpty()) put("songs", JSONArray().apply { songIds.forEach { put(it) } }) }
        .putOpt("index", index)
        .apply { volume?.takeIf { it.isFinite() }?.let { put("volume", it.coerceIn(0f, 1f).toDouble()) } }

    companion object {
        fun fromJson(o: JSONObject): LinkCommand? = runCatching {
            val songs = o.optJSONArray("songs")
            LinkCommand(
                seq = o.getLong("seq"),
                action = LinkAction.valueOf(o.getString("action").uppercase()),
                positionMs = if (o.has("positionMs")) o.getLong("positionMs") else null,
                songIds = if (songs == null) emptyList() else List(songs.length()) { songs.getLong(it) },
                index = if (o.has("index")) o.getInt("index") else null,
                volume = if (!o.isNull("volume")) o.optDouble("volume").takeIf { it.isFinite() }?.toFloat()?.coerceIn(0f, 1f) else null,
            )
        }.getOrNull()
    }
}

/** The answer to [PhoneLinkPaths.PATH_COMMANDS]: the commands after the phone's mark, and the mark to ask from next. */
data class LinkCommands(val commands: List<LinkCommand>, val latest: Long) {
    fun toJson(): String = JSONObject()
        .put("latest", latest)
        .put("commands", JSONArray().apply { commands.forEach { put(it.toJsonObject()) } })
        .toString()

    companion object {
        fun fromJson(json: String): LinkCommands? = runCatching {
            val o = JSONObject(json)
            val array = o.optJSONArray("commands") ?: JSONArray()
            LinkCommands(List(array.length()) { array.getJSONObject(it) }.mapNotNull { LinkCommand.fromJson(it) }, o.getLong("latest"))
        }.getOrNull()
    }
}
