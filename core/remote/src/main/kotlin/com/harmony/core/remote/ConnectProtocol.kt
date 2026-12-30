package com.harmony.core.remote

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Harmony Connect: the phone plays its music on a computer running Harmony
 * for Windows, over the home Wi-Fi.
 *
 *  - **Finding the computer.** The phone broadcasts [DISCOVER_MESSAGE] on UDP
 *    [DISCOVERY_PORT]; every Harmony computer on the network answers with a
 *    [PcInfo].
 *  - **Pairing.** The computer shows a four-digit code. The phone sends it
 *    once ([PairRequest]) and gets a token back, which it keeps and sends
 *    with every request after that ([TOKEN_HEADER]).
 *  - **Playing.** The phone is the remote and keeps the queue; the computer
 *    is the speaker. The phone serves the song file over HTTP (with byte
 *    ranges, so the computer can seek) and tells the computer to play it
 *    ([PlayRequest]); play, pause and seek follow as [ControlRequest]s.
 *  - **Staying in step.** The phone reads the computer's [RemoteStatus] a
 *    couple of times a second: where it is in the song, whether it finished,
 *    and whether someone pressed next or previous on the computer.
 */
object Connect {
    const val VERSION = 1
    const val HTTP_PORT = 47800
    const val DISCOVERY_PORT = 47801
    /**
     * The phone's file server (covers, the library, songs sent to the computer). A fixed
     * port so a computer on the USB cable can reach it through `adb forward`.
     * Only Wi-Fi can use a free port when this one is taken.
     */
    const val PHONE_FILES_PORT = 47802
    /** The computer as seen over the USB cable: `adb reverse` maps the phone's own [HTTP_PORT] to it. */
    const val USB_HOST = com.harmony.core.model.CONNECT_USB_HOST
    const val DISCOVER_MESSAGE = "HARMONY-DISCOVER 1"
    const val TOKEN_HEADER = "X-Harmony-Token"

    /**
     * A random id the phone makes for each time it starts playing on a
     * computer, sent with every request of that session. The computer refuses
     * requests from a session that has ended (HTTP [SESSION_ENDED]), so a late
     * request from an old connection can't start or stop anything. Phones
     * from before it send none; their token alone is the session then.
     */
    const val SESSION_HEADER = "X-Harmony-Session"

    /** The answer to a request from a session that is over: the phone ends its side too. */
    const val SESSION_ENDED = 409

    const val PATH_INFO = "/info"
    const val PATH_PAIR = "/pair"
    const val PATH_PLAY = "/play"
    const val PATH_CONTROL = "/control"
    const val PATH_VOLUME = "/volume"
    const val PATH_STATUS = "/status"
    const val PATH_DISCONNECT = "/disconnect"

    /**
     * Universal Queue (see core/remote/queue): commands, and what changed
     * since a revision (`?from=<revision>&wait=<ms>`). A computer without it
     * answers 404, and the phone keeps to the queue of its own.
     */
    const val PATH_QUEUE_COMMANDS = "/queue/commands"
    const val PATH_QUEUE_SINCE = "/queue/since"

    /**
     * A song of the computer's own library, for a phone to play or keep:
     * `/media/<id>?t=<token>`, with ranges and a validator ([HttpResponse.ranged]).
     * The token rides in the address because a media player sends no headers
     * of ours. 503 with Retry-After while the computer is still converting it
     * to FLAC (a format the phone can't play); 404 when it isn't there.
     */
    const val PATH_MEDIA = "/media/"
    const val MEDIA_TOKEN = "t"

    /** The address of the computer's song [id] at [host]:[port], for the phone of [token]. */
    fun mediaUrl(host: String, port: Int, id: String, token: String): String =
        "http://$host:$port$PATH_MEDIA${java.net.URLEncoder.encode(id, "UTF-8")}?$MEDIA_TOKEN=${java.net.URLEncoder.encode(token, "UTF-8")}"

    /**
     * The shared queue's content key of the computer [pcId]'s song [id]
     * ("pc:<computer>:<song>"), and back. The phone plays such a song from its
     * own cache; the computer, told to play it, plays its own file.
     */
    fun pcKey(pcId: String, id: String) = "pc:$pcId:$id"
    fun pcSongOf(key: String, pcId: String): String? = key.takeIf { it.startsWith("pc:$pcId:") }?.removePrefix("pc:$pcId:")
}

/** What the computer has for a [Connect.PATH_MEDIA] request. */
sealed interface ServedMedia {
    /** Here it is. */
    class Ready(val source: RangeSource, val contentType: String) : ServedMedia
    /** Being made ready (converted): ask again in [retryAfterS] seconds. */
    class Preparing(val retryAfterS: Int) : ServedMedia
    /** No such song (gone from the library, or never there). */
    data object Missing : ServedMedia
}

/** A Harmony computer, as it answers discovery and [Connect.PATH_INFO]. */
data class PcInfo(
    val id: String,
    val name: String,
    val port: Int,
    val version: Int = Connect.VERSION,
    /** Filled in by the phone from where the answer came from. */
    val host: String = "",
) {
    fun toJson(): String = JSONObject()
        .put("type", TYPE)
        .put("id", id)
        .put("name", name)
        .put("port", port)
        .put("version", version)
        .toString()

    companion object {
        const val TYPE = "harmony-pc"

        /** Null when [json] isn't a Harmony computer's answer. */
        fun fromJson(json: String, host: String = ""): PcInfo? = runCatching {
            val o = JSONObject(json)
            if (o.optString("type") != TYPE) return null
            PcInfo(o.getString("id"), o.getString("name"), o.getInt("port"), o.optInt("version", 1), host)
        }.getOrNull()
    }
}

data class PairRequest(val code: String, val phoneName: String) {
    fun toJson(): String = JSONObject().put("code", code).put("phone", phoneName).toString()

    companion object {
        fun fromJson(json: String): PairRequest? = runCatching {
            val o = JSONObject(json)
            PairRequest(o.getString("code"), o.optString("phone", "Phone"))
        }.getOrNull()
    }
}

/** A song as the computer needs it: what to show, and where to fetch the audio. */
data class RemoteTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    /** The audio file, served by the phone, with ranges. */
    val url: String,
    /** The cover, served by the phone; null when the song has none. */
    val artUrl: String? = null,
    /** Lossless, bit depth, sample rate: shown as is ("FLAC 24/96"). */
    val quality: String? = null,
    /**
     * Which audio this is, the same in every session (the shared queue's
     * content key, "dev:<phone>:<song>"), so a copy cached before is used
     * again. Null from older phones: the computer then makes one up.
     */
    val key: String? = null,
) {
    fun toJsonObject(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("artist", artist)
        .put("album", album)
        .put("durationMs", durationMs)
        .put("url", url)
        .putOpt("artUrl", artUrl)
        .putOpt("quality", quality)
        .putOpt("key", key)

    companion object {
        fun fromJson(o: JSONObject): RemoteTrack = RemoteTrack(
            id = o.getString("id"),
            title = o.optString("title"),
            artist = o.optString("artist"),
            album = o.optString("album"),
            durationMs = o.optLong("durationMs"),
            url = o.getString("url"),
            artUrl = o.optString("artUrl").takeIf { it.isNotEmpty() },
            quality = o.optString("quality").takeIf { it.isNotEmpty() },
            key = o.optString("key").takeIf { it.isNotEmpty() },
        )
    }
}

/**
 * Play [track] from [positionMs]; [upNext] is what the phone's queue plays next.
 *
 * With [autoAdvance] the computer may go straight on to `upNext[0]` (when it
 * has a [RemoteTrack.url]) at the end of the song, or when next is pressed on
 * the computer, without waiting for the phone; its status then names the new
 * song and the phone follows. [followUp] marks the phone catching up with
 * that (or only updating what's next): if the computer already plays [track]
 * it keeps playing it as it is.
 *
 * [shuffle] and [repeat] are the phone's modes, so the computer's buttons show
 * them (null from phones that don't send them); pressing them on the computer
 * comes back as [RemoteRequest.SHUFFLE] / [RemoteRequest.REPEAT].
 */
data class PlayRequest(
    val track: RemoteTrack,
    val positionMs: Long,
    val playing: Boolean,
    val phoneName: String,
    val upNext: List<RemoteTrack> = emptyList(),
    val autoAdvance: Boolean = false,
    val followUp: Boolean = false,
    val shuffle: Boolean? = null,
    val repeat: RemoteRepeat? = null,
    /** The phone's crossfade, seconds (0: none), for the songs it sends; null from older phones. */
    val crossfadeSeconds: Int? = null,
) {
    fun toJson(): String = JSONObject()
        .put("track", track.toJsonObject())
        .put("positionMs", positionMs)
        .put("playing", playing)
        .put("phone", phoneName)
        .put("upNext", JSONArray().apply { upNext.forEach { put(it.toJsonObject()) } })
        .put("autoAdvance", autoAdvance)
        .put("followUp", followUp)
        .putOpt("shuffle", shuffle)
        .putOpt("repeat", repeat?.name?.lowercase(Locale.ROOT))
        .putOpt("crossfade", crossfadeSeconds)
        .toString()

    companion object {
        fun fromJson(json: String): PlayRequest? = runCatching {
            val o = JSONObject(json)
            val next = o.optJSONArray("upNext")
            PlayRequest(
                track = RemoteTrack.fromJson(o.getJSONObject("track")),
                positionMs = o.optLong("positionMs"),
                playing = o.optBoolean("playing", true),
                phoneName = o.optString("phone", "Phone"),
                upNext = if (next == null) emptyList() else List(next.length()) { RemoteTrack.fromJson(next.getJSONObject(it)) },
                autoAdvance = o.optBoolean("autoAdvance", false),
                followUp = o.optBoolean("followUp", false),
                shuffle = if (o.has("shuffle")) o.optBoolean("shuffle") else null,
                repeat = o.optString("repeat").takeIf { it.isNotEmpty() }
                    ?.let { r -> runCatching { RemoteRepeat.valueOf(r.uppercase(Locale.ROOT)) }.getOrNull() },
                crossfadeSeconds = if (o.has("crossfade")) o.optInt("crossfade").coerceIn(0, 12) else null,
            )
        }.getOrNull()
    }
}

enum class ControlAction { PLAY, PAUSE, SEEK, STOP }

data class ControlRequest(val action: ControlAction, val positionMs: Long? = null) {
    fun toJson(): String = JSONObject().put("action", action.name.lowercase(Locale.ROOT)).putOpt("positionMs", positionMs).toString()

    companion object {
        fun fromJson(json: String): ControlRequest? = runCatching {
            val o = JSONObject(json)
            val action = ControlAction.valueOf(o.getString("action").uppercase(Locale.ROOT))
            ControlRequest(action, if (o.has("positionMs")) o.getLong("positionMs") else null)
        }.getOrNull()
    }
}

enum class RemoteState { IDLE, LOADING, PLAYING, PAUSED, ENDED, ERROR }

/** The phone's repeat mode. */
enum class RemoteRepeat { OFF, ALL, ONE }

/**
 * Something pressed on the computer that the phone, which owns the queue, has
 * to act on: next, previous, shuffle on/off, the next repeat mode. Phones that
 * don't know one ignore it.
 */
enum class RemoteRequest { NEXT, PREVIOUS, SHUFFLE, REPEAT }

data class RemoteStatus(
    val state: RemoteState,
    val trackId: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val volume: Float = 1f,
    val error: String? = null,
    /** Pressed on the computer since the phone last asked. */
    val requests: List<RemoteRequest> = emptyList(),
    /** The number of the last of [requests] (0: an older computer, which doesn't number them). */
    val requestsSeq: Long = 0,
) {
    val playing: Boolean get() = state == RemoteState.PLAYING || state == RemoteState.LOADING

    fun toJson(): String = JSONObject()
        .put("state", state.name.lowercase(Locale.ROOT))
        .putOpt("trackId", trackId)
        .put("positionMs", positionMs)
        .put("durationMs", durationMs)
        .put("volume", volume.toDouble())
        .putOpt("error", error)
        .put("requests", JSONArray().apply { requests.forEach { put(it.name.lowercase(Locale.ROOT)) } })
        .put("requestsSeq", requestsSeq)
        .toString()

    companion object {
        fun fromJson(json: String): RemoteStatus? = runCatching {
            val o = JSONObject(json)
            val req = o.optJSONArray("requests")
            RemoteStatus(
                state = RemoteState.valueOf(o.getString("state").uppercase(Locale.ROOT)),
                trackId = o.optString("trackId").takeIf { it.isNotEmpty() },
                positionMs = o.optLong("positionMs"),
                durationMs = o.optLong("durationMs"),
                volume = o.optDouble("volume", 1.0).toFloat(),
                error = o.optString("error").takeIf { it.isNotEmpty() },
                requests = if (req == null) emptyList() else List(req.length()) {
                    runCatching { RemoteRequest.valueOf(req.getString(it).uppercase(Locale.ROOT)) }.getOrNull()
                }.filterNotNull(),
                requestsSeq = o.optLong("requestsSeq"),
            )
        }.getOrNull()
    }
}

data class VolumeRequest(val volume: Float) {
    fun toJson(): String = JSONObject().put("volume", volume.toDouble()).toString()

    companion object {
        fun fromJson(json: String): VolumeRequest? = runCatching {
            VolumeRequest(JSONObject(json).getDouble("volume").toFloat().coerceIn(0f, 1f))
        }.getOrNull()
    }
}
