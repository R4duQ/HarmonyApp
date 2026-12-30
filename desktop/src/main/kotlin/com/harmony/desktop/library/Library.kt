package com.harmony.desktop.library

import com.harmony.desktop.engine.FfmpegTools
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** A song in the computer's music folders. */
data class LocalTrack(
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val durationMs: Long = 0,
    val codec: String? = null,
    val sampleRate: Int? = null,
    val bitDepth: Int? = null,
    val bitrateKbps: Int? = null,
    val modified: Long = 0,
    val hasCover: Boolean = false,
) {
    val lossless: Boolean get() = codec in LOSSLESS

    /** "FLAC 24/96", "MP3 320": the sound quality at a glance. */
    val quality: String
        get() {
            val c = codec?.uppercase(Locale.ROOT)?.let { if (it == "PCM_S16LE" || it == "PCM_S24LE") "WAV" else it } ?: "AUDIO"
            return if (lossless && bitDepth != null && sampleRate != null) {
                val khz = sampleRate / 1000.0
                "$c $bitDepth/${if (khz % 1.0 == 0.0) khz.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, khz)}"
            } else if (bitrateKbps != null) "$c $bitrateKbps" else c
        }

    fun toJson(): JSONObject = JSONObject()
        .put("path", path).put("title", title).put("artist", artist).put("album", album)
        .putOpt("albumArtist", albumArtist).putOpt("track", trackNumber).putOpt("disc", discNumber)
        .putOpt("year", year).putOpt("genre", genre).put("durationMs", durationMs).putOpt("codec", codec)
        .putOpt("sampleRate", sampleRate).putOpt("bitDepth", bitDepth).putOpt("kbps", bitrateKbps)
        .put("modified", modified).put("cover", hasCover)

    companion object {
        val LOSSLESS = setOf("flac", "alac", "wavpack", "ape", "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le", "tta", "dsd_lsbf", "dsd_msbf")

        fun fromJson(o: JSONObject) = LocalTrack(
            path = o.getString("path"), title = o.optString("title"), artist = o.optString("artist"), album = o.optString("album"),
            albumArtist = o.optString("albumArtist").ifEmpty { null },
            trackNumber = o.optInt("track", -1).takeIf { it >= 0 }, discNumber = o.optInt("disc", -1).takeIf { it >= 0 },
            year = o.optInt("year", -1).takeIf { it > 0 }, genre = o.optString("genre").ifEmpty { null },
            durationMs = o.optLong("durationMs"), codec = o.optString("codec").ifEmpty { null },
            sampleRate = o.optInt("sampleRate", -1).takeIf { it > 0 }, bitDepth = o.optInt("bitDepth", -1).takeIf { it > 0 },
            bitrateKbps = o.optInt("kbps", -1).takeIf { it > 0 }, modified = o.optLong("modified"), hasCover = o.optBoolean("cover"),
        )
    }
}

/** Reads a song's tags and format with ffprobe. */
object Ffprobe {
    private val watchdog = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "harmony-ffprobe-watchdog").apply { isDaemon = true }
    }

    fun read(file: File, ffprobe: String = FfmpegTools.ffprobe): LocalTrack? = probe(file.absolutePath, ffprobe)

    /** [source] is a file path or a URL (a phone's song). */
    fun probe(source: String, ffprobe: String = FfmpegTools.ffprobe): LocalTrack? {
        val file = File(source)
        val process = runCatching {
            ProcessBuilder(
                ffprobe, "-v", "error", "-print_format", "json", "-show_format", "-show_streams", source,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        }.getOrNull() ?: return null
        val timedOut = AtomicBoolean(false)
        val killer = watchdog.schedule({
            timedOut.set(true)
            process.destroyForcibly()
        }, 20, TimeUnit.SECONDS)
        return try {
            val text = process.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
            if (timedOut.get() || !process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                null
            } else {
                parse(text, file)
            }
        } catch (_: Exception) {
            process.destroyForcibly()
            null
        } finally {
            killer.cancel(false)
            if (process.isAlive) process.destroyForcibly()
        }
    }

    internal fun parse(json: String, file: File): LocalTrack? = runCatching {
        val root = JSONObject(json)
        val streams = root.optJSONArray("streams") ?: JSONArray()
        var audio: JSONObject? = null
        var cover = false
        for (i in 0 until streams.length()) {
            val s = streams.getJSONObject(i)
            when (s.optString("codec_type")) {
                "audio" -> if (audio == null) audio = s
                "video" -> cover = true
            }
        }
        val a = audio ?: return null
        val format = root.optJSONObject("format") ?: JSONObject()
        val tags = HashMap<String, String>()
        fun collect(o: JSONObject?) {
            val t = o?.optJSONObject("tags") ?: return
            for (k in t.keys()) tags.putIfAbsent(k.lowercase(Locale.ROOT), t.optString(k))
        }
        collect(format)
        collect(a)
        val durationS = format.optString("duration").toDoubleOrNull() ?: a.optString("duration").toDoubleOrNull() ?: 0.0
        val codec = a.optString("codec_name").ifEmpty { null }
        val bits = a.optString("bits_per_raw_sample").toIntOrNull()?.takeIf { it > 0 }
            ?: a.optInt("bits_per_sample", 0).takeIf { it > 0 }
            ?: if (codec == "flac" || codec?.startsWith("pcm_s16") == true) 16 else null
        val bitrate = (a.optString("bit_rate").toLongOrNull() ?: format.optString("bit_rate").toLongOrNull())?.let { (it / 1000).toInt() }
        LocalTrack(
            path = file.absolutePath,
            title = tags["title"]?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension,
            artist = tags["artist"]?.takeIf { it.isNotBlank() } ?: tags["album_artist"] ?: "Unknown artist",
            album = tags["album"]?.takeIf { it.isNotBlank() } ?: file.parentFile?.name ?: "Unknown album",
            albumArtist = tags["album_artist"] ?: tags["albumartist"],
            trackNumber = tags["track"]?.substringBefore('/')?.trim()?.toIntOrNull(),
            discNumber = tags["disc"]?.substringBefore('/')?.trim()?.toIntOrNull(),
            year = (tags["date"] ?: tags["year"])?.take(4)?.toIntOrNull(),
            genre = tags["genre"],
            durationMs = (durationS * 1000).toLong(),
            codec = codec,
            sampleRate = a.optString("sample_rate").toIntOrNull(),
            bitDepth = bits,
            bitrateKbps = bitrate,
            modified = file.lastModified(),
            hasCover = cover,
        )
    }.getOrNull()
}

/**
 * Finds every song under the chosen folders. Songs already known and not
 * changed since are taken from [known]; the rest are read with ffprobe, a
 * few at a time.
 */
class LibraryScanner(private val read: (File) -> LocalTrack? = { Ffprobe.read(it) }) {
    /** A folder that isn't there now (a drive unplugged, a network share away) keeps its known songs. */
    fun scan(folders: List<File>, known: Map<String, LocalTrack>, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): List<LocalTrack> {
        val (there, away) = folders.partition { it.isDirectory }
        val kept = away.flatMap { root -> known.values.filter { File(it.path).startsWith(root) } }
        val files = there.flatMap { root ->
            root.walkTopDown().onEnter { !it.name.startsWith(".") }.filter { it.isFile && it.extension.lowercase(Locale.ROOT) in EXTENSIONS }.toList()
        }.distinctBy { it.absolutePath }
        val done = AtomicInteger()
        onProgress(0, files.size)
        val pool = Executors.newFixedThreadPool(THREADS)
        try {
            val futures = files.map { f ->
                pool.submit<LocalTrack?> {
                    val cached = known[f.absolutePath]
                    // One that can't be read just now (being written, locked) stays as it was known.
                    val track = if (cached != null && cached.modified == f.lastModified()) cached else read(f) ?: cached
                    onProgress(done.incrementAndGet(), files.size)
                    track
                }
            }
            return (futures.mapNotNull { runCatching { it.get() }.getOrNull() } + kept).distinctBy { it.path }
        } finally {
            pool.shutdownNow()
        }
    }

    companion object {
        val EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "aiff", "aif", "wma", "ape", "wv", "dsf", "dff", "alac", "mka")
        private const val THREADS = 4
    }
}

/** The library as last scanned, kept on disk so the app opens with it at once. */
class LibraryCache(private val file: File) {
    fun load(): List<LocalTrack> = runCatching {
        val arr = JSONArray(file.readText())
        List(arr.length()) { LocalTrack.fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    @Synchronized
    fun save(tracks: List<LocalTrack>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.${UUID.randomUUID()}.tmp")
        try {
            tmp.writeText(JSONArray().apply { tracks.forEach { put(it.toJson()) } }.toString())
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: Exception) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}

/** Covers pulled out of the files with ffmpeg, once, into [dir]. */
class CoverCache(private val dir: File, private val ffmpeg: () -> String = { FfmpegTools.ffmpeg }) {
    fun coverFor(track: LocalTrack): File? {
        if (!track.hasCover) return null
        val k = key(track)
        val out = File(dir, "$k.jpg")
        if (out.isFile && out.length() > 0) return out
        dir.mkdirs()
        val tmp = File(dir, "$k.${UUID.randomUUID()}.tmp.jpg")
        var p: Process? = null
        val ok = try {
            p = ProcessBuilder(
                ffmpeg(), "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-i", track.path,
                "-an", "-map", "0:v:0", "-frames:v", "1", "-vf", "scale=600:-2", tmp.absolutePath,
            ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            if (!p.waitFor(20, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                false
            } else {
                p.exitValue() == 0 && tmp.isFile && tmp.length() > 0
            }
        } catch (_: Exception) {
            p?.destroyForcibly()
            false
        } finally {
            if (p?.isAlive == true) p.destroyForcibly()
        }
        if (ok) {
            val moved = runCatching {
                try {
                    Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: Exception) {
                    Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
                }
                true
            }.getOrDefault(false)
            if (tmp.exists()) tmp.delete()
            if (moved && out.isFile && out.length() > 0) return out
        } else {
            if (tmp.exists()) tmp.delete()
        }
        return out.takeIf { it.isFile && it.length() > 0 }
    }

    private fun key(track: LocalTrack): String {
        val d = MessageDigest.getInstance("SHA-1").digest("${track.path}|${track.modified}".toByteArray())
        return d.joinToString("") { "%02x".format(Locale.ROOT, it) }.take(24)
    }
}
