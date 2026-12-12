package com.harmony.feature.downloads.queue

import org.json.JSONObject

/**
 * What a job needs beyond the song, saved with it as JSON
 * (download_jobs.payload), so the worker can do it after a restart.
 */
data class JobPayload(
    /** A YouTube or FLAC link. */
    val url: String? = null,
    /** The file's name before the extension, for a link. */
    val baseName: String? = null,
    /** What to ask Soulseek. */
    val query: String? = null,
    /** A SoulseekFormatPreference name. */
    val soulseekPreference: String? = null,
    /** The Soulseek file the listener tapped: asked first. */
    val peerUsername: String? = null,
    val peerPath: String? = null,
    /** How many Soulseek peers to try before giving up. */
    val maxSources: Int? = null,
    /** Compare the file's tags and length with the song before saving it. */
    val checkIdentity: Boolean = true,
    /** Run Harmony's spectral check once the song is saved. */
    val inspect: Boolean = false,
    /** Wait for the library scan, so the song can be found right after (the Spotify import). */
    val scanNow: Boolean = false,
    /** Optional source ids added without changing the table or invalidating older jobs. */
    val tidalId: String? = null,
    val qobuzId: String? = null,
    /** A provider requested a check but another provider answered about this recording. */
    val checkThisTrackOnly: Boolean = false,
) {
    fun encode(): String? {
        if (this == JobPayload()) return null
        return JSONObject().apply {
            url?.let { put("url", it) }
            baseName?.let { put("baseName", it) }
            query?.let { put("query", it) }
            soulseekPreference?.let { put("soulseekPreference", it) }
            peerUsername?.let { put("peerUsername", it) }
            peerPath?.let { put("peerPath", it) }
            maxSources?.let { put("maxSources", it) }
            if (!checkIdentity) put("checkIdentity", false)
            if (inspect) put("inspect", true)
            if (scanNow) put("scanNow", true)
            tidalId?.let { put("tidalId", it) }
            qobuzId?.let { put("qobuzId", it) }
            if (checkThisTrackOnly) put("checkThisTrackOnly", true)
        }.toString()
    }

    companion object {
        /** A payload this version cannot read gives an empty one: the job still runs on the song alone. */
        fun decode(json: String?): JobPayload {
            if (json.isNullOrBlank()) return JobPayload()
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return JobPayload()
            fun text(key: String) = if (o.has(key) && !o.isNull(key)) o.optString(key) else null
            return JobPayload(
                url = text("url"),
                baseName = text("baseName"),
                query = text("query"),
                soulseekPreference = text("soulseekPreference"),
                peerUsername = text("peerUsername"),
                peerPath = text("peerPath"),
                maxSources = if (o.has("maxSources")) o.optInt("maxSources") else null,
                checkIdentity = o.optBoolean("checkIdentity", true),
                inspect = o.optBoolean("inspect", false),
                scanNow = o.optBoolean("scanNow", false),
                tidalId = text("tidalId"),
                qobuzId = text("qobuzId"),
                checkThisTrackOnly = o.optBoolean("checkThisTrackOnly", false),
            )
        }
    }
}
