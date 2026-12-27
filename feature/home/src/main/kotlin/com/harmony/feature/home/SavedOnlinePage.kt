package com.harmony.feature.home

import android.content.Context
import com.harmony.domain.online.ArtistMix
import com.harmony.domain.online.CatalogArtist
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogTrack
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** The Online page as it last was, kept on the phone: shown at once, before anything is asked online. */
internal class SavedOnlinePage(context: Context) {
    private val file = File(context.filesDir, "online-page.json")

    fun write(s: OnlineHomeState) {
        val json = JSONObject()
            .put("recommended", s.recommended.json()).put("because", s.because).put("becausePicked", s.becausePicked)
            .put("mixes", JSONArray(s.mixes.map { it.json() })).put("again", s.again.json())
            .put("more", s.more?.json()).put("moreFinished", s.moreFinished)
            .put("similar", JSONArray(s.similarArtists.map { JSONObject().put("name", it.name).put("image", it.imageUrl) }))
        try {
            file.writeText(json.toString())
        } catch (_: java.io.IOException) {
            // Half a page doesn't read as one: next time starts empty, as the first time did.
        }
    }

    /** [into] with the saved page in it; [into] itself when there is none, or it can't be read. */
    fun read(into: OnlineHomeState): OnlineHomeState = try {
        val json = JSONObject(file.readText())
        into.copy(
            recommended = json.getJSONArray("recommended").tracks(), because = json.text("because"), becausePicked = json.getBoolean("becausePicked"),
            mixes = json.getJSONArray("mixes").objects().map { it.mix() }, again = json.getJSONArray("again").tracks(),
            more = json.optJSONObject("more")?.mix(), moreFinished = json.getInt("moreFinished"),
            similarArtists = json.getJSONArray("similar").objects().map { CatalogArtist(it.getString("name"), it.text("image")) },
        )
    } catch (_: java.io.IOException) {
        into
    } catch (_: org.json.JSONException) {
        into
    }

    fun delete() { file.delete() }

    private fun ArtistMix.json() = JSONObject().put("artist", artist).put("tracks", tracks.json())
    private fun JSONObject.mix() = ArtistMix(getString("artist"), getJSONArray("tracks").tracks())

    private fun List<CatalogTrack>.json() = JSONArray(map {
        JSONObject().put("id", it.videoId).put("title", it.title).put("artists", JSONArray(it.artists)).put("album", it.album)
            .put("ms", it.durationMs).put("kind", it.kind.name).put("year", it.year)
    })
    private fun JSONArray.tracks() = objects().mapNotNull { t ->
        val artists = t.getJSONArray("artists")
        CatalogTrack(
            t.getString("id"), t.getString("title"), (0 until artists.length()).map(artists::getString), t.text("album"), null,
            if (t.isNull("ms")) null else t.getLong("ms"), CatalogKind.entries.firstOrNull { it.name == t.getString("kind") } ?: return@mapNotNull null, null, null, t.text("year"),
        )
    }

    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else getString(key)
}
