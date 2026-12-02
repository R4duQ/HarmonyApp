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
            )
        }.getOrNull()
    }
}

/** Something pressed on the computer for the phone to do. */
enum class LinkAction { PLAY, PAUSE, NEXT, PREVIOUS, SEEK, SHUFFLE, REPEAT }

/** One press, numbered in the order the computer took them. [positionMs] goes with [LinkAction.SEEK]. */
data class LinkCommand(val seq: Long, val action: LinkAction, val positionMs: Long? = null) {
    fun toJsonObject(): JSONObject = JSONObject()
        .put("seq", seq)
        .put("action", action.name.lowercase())
        .putOpt("positionMs", positionMs)

    companion object {
        fun fromJson(o: JSONObject): LinkCommand? = runCatching {
            LinkCommand(
                seq = o.getLong("seq"),
                action = LinkAction.valueOf(o.getString("action").uppercase()),
                positionMs = if (o.has("positionMs")) o.getLong("positionMs") else null,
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
