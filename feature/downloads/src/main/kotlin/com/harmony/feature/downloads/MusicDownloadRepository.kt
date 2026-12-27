package com.harmony.feature.downloads

import kotlinx.coroutines.runInterruptible
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import com.harmony.domain.library.dolby.DolbyFolders
import com.harmony.domain.online.CatalogTrack
import kotlinx.coroutines.ensureActive

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Environment
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.harmony.core.common.crash.DiagnosticsLog
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MusicDownloadRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    // Lazy: most of this repository never touches SpotiFLAC, and its engine is heavy to set up.
    private val spotiFlac: dagger.Lazy<SpotiFlacDownloadEngine>,
) {
    private val downloadManager: DownloadManager =
        context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    private val ytdlpInitMutex = Mutex()
    private val ytdlpUpdateMutex = Mutex()
    @Volatile private var ytdlpReady = false
    @Volatile private var ytdlpUpdatedThisProcess = false

    private val bundledFfmpeg by lazy { BundledFfmpeg(context) }

    /** Background lookups the caller stops waiting for at a deadline; see [awaitWithin]. */
    private val lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val downloaderPreferences by lazy {
        context.getSharedPreferences("harmony_downloader", Context.MODE_PRIVATE)
    }

    suspend fun identify(input: String): IdentifiedTrack = withContext(Dispatchers.IO) {
        val trimmed = input.trim()
        require(trimmed.isNotBlank()) { "Paste a YouTube link or enter an artist and song title." }

        if (!looksLikeYouTubeUrl(trimmed)) {
            return@withContext parseFreeText(trimmed)
        }

        // oEmbed is deliberately used for fast identification. yt-dlp itself is
        // only initialized when the user actually starts a conversion.
        val endpoint = buildString {
            append("https://www.youtube.com/oembed?format=json&url=")
            append(URLEncoder.encode(trimmed, StandardCharsets.UTF_8.toString()))
        }
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Harmony/1.0 Android")
        }

        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalArgumentException("YouTube couldn't identify this link (HTTP $code).")
            }
            val json = connection.inputStream.bufferedReader().use { it.readText() }
            val objectJson = JSONObject(json)
            val sourceTitle = objectJson.optString("title").trim()
            val author = objectJson.optString("author_name").trim()
            if (sourceTitle.isBlank()) {
                throw IllegalArgumentException("YouTube returned no title for this link.")
            }
            parseYouTubeMetadata(
                sourceTitle = sourceTitle,
                author = author,
                thumbnailUrl = objectJson.optString("thumbnail_url").takeIf { it.isNotBlank() },
            )
        } finally {
            connection.disconnect()
        }
    }

    fun isYouTubeUrl(value: String): Boolean = looksLikeYouTubeUrl(value.trim())

    /**
     * Real text search for the SpotiFLAC flow: several phrasings on Deezer,
     * then Apple Music, all filtered by the same strict title/artist check.
     * See [SpotiFlacTrackSearch].
     */
    suspend fun searchSpotiFlacTracks(
        rawQuery: String,
        target: CatalogTrack? = null,
        preferAtmosIds: Boolean = false,
    ): List<SpotiFlacSearchCandidate> =
        withContext(Dispatchers.IO) {
            val query = rawQuery.trim().replace(Regex("\\s+"), " ")
            validateSpotiFlacQuery(query)
            val startedAt = SystemClock.elapsedRealtime()
            val resolvedQuery = if (looksLikeYouTubeUrl(query)) identify(query).displayName else query
            var found = -1
            try {
                SpotiFlacTrackSearch(
                    fetch = { url -> fetchMetadata(url) },
                    providers = { q, limit -> spotiFlac.get().searchProviderTracks(q, limit) },
                    preferAtmosIds = preferAtmosIds,
                ).search(resolvedQuery, target).also { found = it.size }
            } finally {
                // Before any download: how long finding the song took (no query text in the log).
                DiagnosticsLog.line("SEARCH", "done ms=${SystemClock.elapsedRealtime() - startedAt} results=$found mix=${target != null}")
            }
        }

    private fun fetchMetadata(url: String): SearchResponse {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 12_000
            requestMethod = "GET"
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Harmony/1.0 Android MetadataSearch")
        }
        return try {
            val code = connection.responseCode
            val body = if (code in 200..299) connection.inputStream.bufferedReader().use { it.readText() } else ""
            SearchResponse(code, body)
        } finally {
            connection.disconnect()
        }
    }

    suspend fun resolveSpotiFlacTrack(candidate: SpotiFlacSearchCandidate): IdentifiedTrack {
        require(candidate.metadataId.isNotBlank()) { "The selected metadata result has no track ID." }
        val selected = candidate.toIdentifiedTrack()
        if (selected.metadataId == null || selected.isrc != null) return selected
        // Deezer only adds the ISRC, album and a larger cover. The search result is
        // enough to download, so a slow or unreachable Deezer must not hold the
        // selection on "Resolving the selected metadata result" indefinitely.
        val startedAt = SystemClock.elapsedRealtime()
        val resolved = awaitWithin(RESOLVE_TIMEOUT_MS, lookupScope) { lookupDeezerTrack(candidate) }
        DiagnosticsLog.line("SEARCH", "identify ms=${SystemClock.elapsedRealtime() - startedAt} isrc=${resolved?.isrc != null}")
        return resolved ?: selected
    }

    /** Deezer's full record for the candidate, or null if Deezer has none. Blocking. */
    private fun lookupDeezerTrack(candidate: SpotiFlacSearchCandidate): IdentifiedTrack? {
        val endpoint = "https://api.deezer.com/track/${URLEncoder.encode(candidate.metadataId, StandardCharsets.UTF_8.toString())}"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 6_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Harmony/1.0 Android MetadataResolve")
        }
        try {
            if (connection.responseCode !in 200..299) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val item = JSONObject(body)
            if (item.has("error")) return null

            val artist = item.optJSONObject("artist")?.optString("name")
                ?.takeIf { it.isNotBlank() }
                ?: candidate.artist
            val title = item.optString("title")
                .ifBlank { candidate.title }
            val albumObject = item.optJSONObject("album")
            val album = albumObject?.optString("title")
                ?.takeIf { it.isNotBlank() }
                ?: candidate.album
            val cover = albumObject?.optString("cover_xl")
                ?.takeIf { it.isNotBlank() }
                ?: albumObject?.optString("cover_big")?.takeIf { it.isNotBlank() }
                ?: candidate.thumbnailUrl
            val durationMs = item.optLong("duration")
                .takeIf { it > 0L }
                ?.times(1000L)
                ?: candidate.durationMs
            val isrc = item.optString("isrc").trim().takeIf { it.isNotBlank() } ?: candidate.isrc

            return candidate.toIdentifiedTrack().copy(
                artist = artist,
                title = title,
                sourceTitle = "$artist - $title",
                thumbnailUrl = cover,
                album = album,
                durationMs = durationMs,
                isrc = isrc,
            )
        } finally {
            connection.disconnect()
        }
    }

    /** Same similarity as the search, so a file is judged by the rule that found it. */
    private fun fuzzyTextScore(expected: String, actual: String): Int = SearchScoring.fuzzy(expected, actual)

    private fun validateSpotiFlacQuery(query: String) {
        if (query.isBlank()) {
            throw IllegalArgumentException("Enter an artist and song title first.")
        }
        if (looksLikeYouTubeUrl(query)) return

        val lettersAndDigits = query.count(Char::isLetterOrDigit)
        if (lettersAndDigits < SPOTIFLAC_MIN_QUERY_CHARS) {
            throw IllegalArgumentException(
                "The SpotiFLAC search is too short. Enter at least $SPOTIFLAC_MIN_QUERY_CHARS letters/numbers, preferably artist and song title."
            )
        }
        if (query.length > SPOTIFLAC_MAX_QUERY_LENGTH) {
            throw IllegalArgumentException("The search is too long. Use a concise artist - song query.")
        }
        if (query.all { !it.isLetterOrDigit() }) {
            throw IllegalArgumentException("Enter a real artist or song title, not only punctuation.")
        }
    }

    fun lastDownloadSource(): DownloadSource = runCatching {
        DownloadSource.valueOf(
            downloaderPreferences.getString(PREF_LAST_DOWNLOAD_SOURCE, null) ?: DownloadSource.SOULSEEK.name
        )
    }.getOrDefault(DownloadSource.SOULSEEK)

    fun rememberDownloadSource(source: DownloadSource) {
        downloaderPreferences.edit().putString(PREF_LAST_DOWNLOAD_SOURCE, source.name).apply()
    }

    fun downloadFolderLabel(): String {
        val uri = selectedDownloadFolderUri()
        return if (uri == null) {
            "Music/Harmony/Downloads"
        } else {
            downloaderPreferences.getString(PREF_DOWNLOAD_FOLDER_LABEL, null)
                ?.takeIf { it.isNotBlank() }
                ?: readableTreeLabel(uri)
        }
    }

    fun hasCustomDownloadFolder(): Boolean = selectedDownloadFolderUri() != null

    /**
     * True when a folder was chosen but Android no longer lets Harmony write
     * to it (an SD card taken out, a grant revoked). Never true for the default.
     */
    fun downloadFolderAccessLost(): Boolean {
        val tree = selectedDownloadFolderUri() ?: return false
        return context.contentResolver.persistedUriPermissions.none { it.uri == tree && it.isWritePermission }
    }

    fun selectDownloadFolder(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        downloaderPreferences.edit()
            .putString(PREF_DOWNLOAD_FOLDER_URI, uri.toString())
            .putString(PREF_DOWNLOAD_FOLDER_LABEL, readableTreeLabel(uri))
            .apply()
    }

    fun useDefaultDownloadFolder() {
        // Keep the persisted SAF permission. Harmony's library scanner may also
        // be using the same folder as a source, so resetting the download target
        // must not silently revoke library access.
        downloaderPreferences.edit()
            .remove(PREF_DOWNLOAD_FOLDER_URI)
            .remove(PREF_DOWNLOAD_FOLDER_LABEL)
            .apply()
    }

    private fun selectedDownloadFolderUri(): Uri? = downloaderPreferences
        .getString(PREF_DOWNLOAD_FOLDER_URI, null)
        ?.takeIf { it.isNotBlank() }
        ?.let(Uri::parse)

    private fun readableTreeLabel(uri: Uri): String {
        val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return uri.lastPathSegment?.let(Uri::decode).orEmpty().ifBlank { "Selected folder" }
        val parts = documentId.split(':', limit = 2)
        val volume = parts.firstOrNull().orEmpty()
        val path = parts.getOrNull(1).orEmpty()
        return when {
            volume.equals("primary", ignoreCase = true) && path.isNotBlank() -> "Internal storage/$path"
            volume.equals("primary", ignoreCase = true) -> "Internal storage"
            path.isNotBlank() -> "$volume/$path"
            volume.isNotBlank() -> volume
            else -> "Selected folder"
        }
    }

    /**
     * Free/local conversion path:
     *  1) yt-dlp downloads the best available audio stream, untouched.
     *  2) Harmony's bundled FFmpeg (the verified library set SpotiFLAC uses, not
     *     yt-dlp's FFmpeg setup) decodes that stream and writes FLAC in app cache.
     *  3) the finished FLAC is copied through MediaStore to Music/Harmony/Downloads.
     *
     * This is a lossless *container/codec conversion*, not a quality restoration:
     * a lossy YouTube source remains lossy information inside the resulting FLAC.
     */
    suspend fun downloadYouTubeAsFlac(
        youtubeUrl: String,
        preferredBaseName: String,
        onProgress: (progressPercent: Float, statusLine: String) -> Unit,
    ): ConvertedFlac = withContext(Dispatchers.IO) {
        require(looksLikeYouTubeUrl(youtubeUrl)) { "Paste a valid YouTube URL first." }

        onProgress(0f, "Preparing downloader…")
        ensureYtDlpReady(onProgress)

        val jobId = UUID.randomUUID().toString()
        val workDir = File(context.cacheDir, "harmony-ytdlp/$jobId").apply { mkdirs() }

        try {
            val source = fetchYouTubeAudio(youtubeUrl, workDir, "bestaudio/best", onProgress = onProgress)

            onProgress(96f, "Converting to FLAC…")
            val flac = File(workDir, "harmony-converted.flac")
            val tags = readYouTubeTags(File(workDir, "$YOUTUBE_SOURCE_NAME.info.json"), preferredBaseName)
            try {
                bundledFfmpeg.run(
                    arguments = YouTubeAudio.ffmpegArguments(source, flac, tags),
                    workDir = workDir,
                    timeoutMs = YOUTUBE_FLAC_TIMEOUT_MS,
                    succeeded = { isFlacFile(flac) },
                )
            } catch (failure: BundledFfmpeg.Failure) {
                throw HarmonyDownloadException(
                    userMessage = if (YouTubeAudio.isOutOfSpace(failure.details)) {
                        "Your phone ran out of storage while converting. Free some space and try again."
                    } else {
                        "The audio downloaded, but Harmony couldn't convert it to FLAC on this phone. Tap Details for the log."
                    },
                    technicalDetails = "${failure.message}\nSource: ${source.name} (${source.length()} B)\n${failure.details}"
                        .take(MAX_TECHNICAL_DETAILS),
                    cause = failure,
                )
            }

            onProgress(99f, "Adding FLAC to the Harmony library…")
            val displayBase = sanitizeFileName(preferredBaseName)
                .ifBlank { sanitizeFileName(tags.title).ifBlank { "Harmony download" } }
            val publishedUri = try {
                publishFlac(flac, "$displayBase.flac")
            } catch (known: HarmonyDownloadException) {
                throw known
            } catch (t: Exception) {
                val technical = t.stackTraceToString()
                throw HarmonyDownloadException(
                    userMessage = if (YouTubeAudio.isOutOfSpace(technical)) {
                        "Your phone is out of storage, so the FLAC couldn't be saved. Free some space and try again."
                    } else {
                        "The FLAC was converted, but Android wouldn't let Harmony save it to Music/Harmony/Downloads. Tap Details for the log."
                    },
                    technicalDetails = technical.take(MAX_TECHNICAL_DETAILS),
                    cause = t,
                )
            }
            val publishedSize = context.contentResolver.openAssetFileDescriptor(publishedUri, "r")
                ?.use { it.length }
                ?.takeIf { it >= 0L }
                ?: flac.length()

            onProgress(100f, "FLAC conversion complete")
            ConvertedFlac(
                uri = publishedUri,
                displayName = "$displayBase.flac",
                sizeBytes = publishedSize,
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    /** Downloads [format] of a video into [workDir], updating yt-dlp and trying once more when YouTube changed its protocol. */
    private suspend fun fetchYouTubeAudio(
        youtubeUrl: String,
        workDir: File,
        format: String,
        outputName: String = YOUTUBE_SOURCE_NAME,
        /** Goes on with what [workDir] has instead of starting again. */
        resume: Boolean = false,
        onProgress: (progressPercent: Float, statusLine: String) -> Unit,
    ): File {
        var attempt = 0
        var lastFailure: Throwable? = null

        while (attempt < 2) {
            attempt += 1
            val processId = "harmony-flac-${workDir.name}-$attempt"

            if (attempt == 2) {
                if (!resume) workDir.deleteRecursively()
                workDir.mkdirs()
                ytdlpCache.deleteRecursively()
                onProgress(0f, "YouTube changed its protocol. Updating yt-dlp and retrying…")
                val updateFailure = updateYtDlpNightly(force = true, onProgress = onProgress)
                if (updateFailure != null) {
                    throw HarmonyDownloadException(
                        userMessage = "Harmony couldn't update its YouTube downloader. Check your connection and try again.",
                        technicalDetails = updateFailure.stackTraceToString().take(MAX_TECHNICAL_DETAILS),
                        cause = updateFailure,
                    )
                }
            }

            try {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                executeYouTubeFlacRequest(
                    youtubeUrl = youtubeUrl,
                    workDir = workDir,
                    format = format,
                    outputName = outputName,
                    processId = processId,
                    onProgress = onProgress,
                )
                lastFailure = null
                break
            } catch (e: CancellationException) {
                runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
                throw e
            } catch (t: Throwable) {
                lastFailure = t
                runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (attempt >= 2 || !looksLikeYoutubeProtocolFailure(t)) break
            }
        }

        if (lastFailure != null) {
            throw friendlyYoutubeFailure(lastFailure)
        }

        return workDir.listFiles().orEmpty()
            .filter { it.isFile && it.length() > 0L && it.extension.lowercase() !in NON_AUDIO_EXTENSIONS }
            .maxByOrNull { it.length() }
            ?: throw HarmonyDownloadException(
                userMessage = "The download finished, but YouTube sent no audio.",
                technicalDetails = "No audio file in ${workDir.absolutePath}: " +
                    workDir.listFiles().orEmpty().joinToString { "${it.name} (${it.length()} B)" },
            )
    }

    /**
     * An online mix's song straight from YouTube: its own AAC (or Opus, when there is no AAC), not
     * re-encoded, in an M4A, tagged as the catalog lists it. [onReady] takes the file before it is deleted.
     * What came of a download that stops half-way stays in [mixWorkDir], and the next one goes on from
     * there; [onWhole] gets YouTube's own file, which also stays while [keepSource] says so.
     */
    internal suspend fun <T> prepareYouTubeM4a(
        track: CatalogTrack,
        videoId: String = track.videoId,
        onProgress: (Float?) -> Unit,
        onWhole: (File) -> Unit = {},
        keepSource: () -> Boolean = { false },
        onReady: suspend (file: File, durationMs: Long) -> T,
    ): T = withContext(Dispatchers.IO) {
        ensureYtDlpReady { _, _ -> }
        val workDir = mixWorkDir(videoId)
        dropOldMixWork(except = workDir)
        workDir.mkdirs()
        val made = File(workDir, "made").apply { deleteRecursively(); mkdirs() }
        var whole = false
        try {
            // Not a child of this download: a picture that doesn't come must not hold the song back.
            val picture = coverScope.async { youTubeCover(videoId) }
            val source = fetchYouTubeAudio(
                // Named by its format too: only the same one can be continued.
                "https://www.youtube.com/watch?v=$videoId", workDir, "bestaudio[ext=m4a]/bestaudio[ext=webm]", "$YOUTUBE_SOURCE_NAME.%(format_id)s", resume = true,
            ) { percent, _ -> onProgress(percent / 100f) }
            whole = true
            onWhole(source)
            val cover = withTimeoutOrNull(COVER_GRACE_MS) { picture.await() }
            val tags = YouTubeAudioTags(track.title, track.artists.joinToString(", "), track.album.orEmpty(), track.year.orEmpty())
            val plain = File(made, "harmony-mix.mp4")
            bundledFfmpeg.run(
                arguments = YouTubeAudio.m4aArguments(source, plain, tags),
                workDir = made,
                timeoutMs = YOUTUBE_FLAC_TIMEOUT_MS,
                succeeded = { plain.length() > 1_024L },
            )
            val tagged = File(made, "harmony-mix-tagged.mp4")
            val written = cover != null && Mp4MetadataWriter.rewrite(
                plain, tagged,
                FlacMetadataWriter.Tags(title = tags.title, artist = tags.artist, album = tags.album, date = tags.year), cover,
            )
            val file = if (written) tagged else plain
            onReady(file, m4aDurationMs(file)).also { if (!keepSource()) workDir.deleteRecursively() }
        } catch (e: Exception) {
            // All of it came and it is no good: the next try starts again.
            if (whole && e !is CancellationException && !keepSource()) workDir.deleteRecursively()
            throw e
        } finally {
            made.deleteRecursively()
        }
    }

    /** Where an online mix's [videoId] is downloaded: the same place each time, so a stopped download goes on. */
    internal fun mixWorkDir(videoId: String): File {
        require(CatalogTrack.isVideoId(videoId)) { "not a video id" }
        return File(context.cacheDir, "harmony-ytdlp/$MIX_WORK$videoId")
    }

    /** YouTube's audio in [workDir], as much of it as came. */
    internal fun mixSource(workDir: File): File? = workDir.listFiles().orEmpty()
        .filter { it.isFile && it.name.startsWith(YOUTUBE_SOURCE_NAME) && (it.extension == "part" || it.extension.lowercase() !in NON_AUDIO_EXTENSIONS) }
        .maxByOrNull { it.lastModified() }

    /** The length YouTube lists for the download in [workDir]; null until yt-dlp wrote it. */
    internal fun mixDurationMs(workDir: File): Long? = workDir.listFiles().orEmpty().firstOrNull { it.name.endsWith(".info.json") }
        ?.let { info -> runCatching { JSONObject(info.readText()).optDouble("duration") }.getOrNull() }
        ?.takeIf { it > 0 }?.let { (it * 1_000).toLong() }

    /** Downloads nobody came back for within a day. */
    private fun dropOldMixWork(except: File) {
        val old = System.currentTimeMillis() - MIX_WORK_KEPT_MS
        except.parentFile?.listFiles { f -> f.name.startsWith(MIX_WORK) && f != except && f.lastModified() < old }?.forEach { it.deleteRecursively() }
    }

    private val coverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** What ordinary YouTube lists for [track]: names and lengths only, nothing is downloaded. */
    internal suspend fun searchYouTube(track: CatalogTrack): List<YouTubeVideo> = withContext(Dispatchers.IO) {
        ensureYtDlpReady { _, _ -> }
        val request = YoutubeDLRequest("ytsearch5:${track.artists.firstOrNull().orEmpty()} ${track.title}").apply {
            addOption("--flat-playlist")
            addOption("--dump-json")
            addOption("--no-update")
        }
        val out = try {
            runInterruptible { YoutubeDL.getInstance().execute(request).out }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw friendlyYoutubeFailure(e)
        }
        out.lines().mapNotNull { line ->
            runCatching {
                val json = JSONObject(line)
                YouTubeVideo(json.getString("id"), json.getString("title"), json.optString("channel"), (json.getDouble("duration") * 1000).toLong())
            }.getOrNull()
        }
    }

    /** "AAC" or "Opus", as the prepared file itself says. */
    internal fun m4aCodec(file: File): String {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            if (extractor.getTrackFormat(0).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS) "Opus" else "AAC"
        } catch (_: Exception) {
            "AAC"
        } finally {
            extractor.release()
        }
    }

    /** Length of a prepared M4A; throws when Android can't read the file. */
    internal suspend fun m4aDurationMs(file: File): Long = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0L }
                ?: throw HarmonyDownloadException("The audio from YouTube has no length.")
        } catch (e: HarmonyDownloadException) {
            throw e
        } catch (e: RuntimeException) {
            throw HarmonyDownloadException("Android couldn't read the audio from YouTube.", e.stackTraceToString().take(MAX_TECHNICAL_DETAILS), e)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** The video's thumbnail cut to the square cover in its middle, or null: a song plays without it. */
    private fun youTubeCover(videoId: String): FlacMetadataWriter.Artwork? {
        for (name in listOf("maxresdefault", "hqdefault")) {
            val bitmap = runCatching {
                val connection = URL("https://i.ytimg.com/vi/$videoId/$name.jpg").openConnection() as HttpURLConnection
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                try {
                    if (connection.responseCode == 200) connection.inputStream.use(BitmapFactory::decodeStream) else null
                } finally {
                    connection.disconnect()
                }
            }.getOrNull() ?: continue
            // hqdefault is 4:3 with black bars around the 16:9 picture.
            val side = minOf(bitmap.height, bitmap.width * 9 / 16)
            val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
            val bytes = java.io.ByteArrayOutputStream().also { square.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
            return FlacMetadataWriter.Artwork(bytes, "image/jpeg", side, side, 24)
        }
        return null
    }

    private suspend fun executeYouTubeFlacRequest(
        youtubeUrl: String,
        workDir: File,
        format: String,
        outputName: String,
        processId: String,
        onProgress: (progressPercent: Float, statusLine: String) -> Unit,
    ) {
        // youtubedl-android adds --js-runtimes with the bundled QuickJS path itself.
        // yt-dlp only downloads: no -x, fixups or metadata embedding, all of which
        // would run yt-dlp's FFmpeg. Harmony converts afterwards with its own.
        val request = YoutubeDLRequest(youtubeUrl).apply {
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("--no-update")
            addOption("-f", format)
            addOption("--fixup", "never")
            addOption("--write-info-json")
            // Without a folder, youtubedl-android turns yt-dlp's cache off.
            addOption("--cache-dir", ytdlpCache.absolutePath)
            addOption("--no-write-playlist-metafiles")
            addOption("-o", File(workDir, "$outputName.%(ext)s").absolutePath)
        }

        // Interruptible, so a cancelled download stops now instead of running to its end.
        runInterruptible {
            YoutubeDL.getInstance().execute(request, processId) { progress, _, line ->
                val cleanStatus = compactYtDlpStatus(line.orEmpty(), progress)
                onProgress(progress.coerceIn(0f, 95f), cleanStatus)
            }
        }
    }

    private fun readYouTubeTags(infoJson: File, fallbackTitle: String): YouTubeAudioTags {
        val info = runCatching { JSONObject(infoJson.readText()) }.getOrNull()
            ?: return YouTubeAudio.tags(fallbackTitle)
        fun text(key: String) = if (info.isNull(key)) "" else info.optString(key)
        return YouTubeAudio.tags(
            fallbackTitle = fallbackTitle,
            title = text("title"),
            track = text("track"),
            artist = text("artist"),
            creator = text("creator"),
            uploader = text("uploader").ifBlank { text("channel") },
            album = text("album"),
            releaseYear = info.optInt("release_year", 0),
            uploadDate = text("upload_date"),
        )
    }

    private fun isFlacFile(file: File): Boolean = file.isFile && file.length() > 1_024L &&
        runCatching {
            val magic = ByteArray(4)
            file.inputStream().use { it.read(magic) } == 4 && String(magic, Charsets.US_ASCII) == "fLaC"
        }.getOrDefault(false)

    /** yt-dlp started and refreshed, FFmpeg unpacked, before the first song asks for them. */
    internal suspend fun warmUpYouTube() = withContext(Dispatchers.IO) {
        try {
            ensureYtDlpReady { _, _ -> }
            bundledFfmpeg.warmUp()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            com.harmony.core.common.crash.DiagnosticsLog.error("ONLINE_MIX", "YouTube downloader not ready ahead", e)
        }
    }

    /** What yt-dlp worked out about YouTube's player, so each song doesn't work it out again. */
    private val ytdlpCache get() = File(context.cacheDir, "yt-dlp")

    private suspend fun ensureYtDlpReady(
        onProgress: (progressPercent: Float, statusLine: String) -> Unit,
    ) {
        if (!ytdlpReady) {
            ytdlpInitMutex.withLock {
                if (!ytdlpReady) {
                    withContext(Dispatchers.IO) {
                        onProgress(0f, "Starting yt-dlp…")
                        initYoutubeDl()
                    }
                    ytdlpReady = true
                }
            }
        }

        // The bundled yt-dlp can age quickly as YouTube changes its extractor.
        // Refresh at most once every 12 hours, and always once per fresh install.
        updateYtDlpNightly(force = false, onProgress = onProgress)
    }

    /**
     * Starts yt-dlp's Python runtime. A half-extracted or stale Python package is
     * the usual reason this fails, so the package is removed and extracted once
     * more before giving up with a message that says which step failed.
     */
    private fun initYoutubeDl() {
        val first = runCatching { YoutubeDL.getInstance().init(context) }.exceptionOrNull() ?: return
        File(context.noBackupFilesDir, "youtubedl-android/packages/python").deleteRecursively()
        val second = runCatching { YoutubeDL.getInstance().init(context) }.exceptionOrNull() ?: return
        val technical = buildString {
            append(second.stackTraceToString())
            append("\n\nFirst attempt:\n")
            append(first.stackTraceToString())
        }
        throw HarmonyDownloadException(
            userMessage = if (YouTubeAudio.isOutOfSpace(technical)) {
                "Your phone doesn't have enough free storage to start the YouTube downloader. Free some space and try again."
            } else {
                "Harmony couldn't start its YouTube downloader on this phone. Tap Details for the log."
            },
            technicalDetails = technical.take(MAX_TECHNICAL_DETAILS),
            cause = second,
        )
    }

    /**
     * Returns the update error instead of immediately aborting. This lets a recent
     * bundled binary continue working if GitHub/update infrastructure is temporarily
     * unavailable; a YouTube protocol failure will force one more update + retry.
     */
    private suspend fun updateYtDlpNightly(
        force: Boolean,
        onProgress: (progressPercent: Float, statusLine: String) -> Unit,
    ): Throwable? = ytdlpUpdateMutex.withLock {
        val now = System.currentTimeMillis()
        val lastUpdate = downloaderPreferences.getLong(PREF_LAST_YTDLP_UPDATE, 0L)
        val freshEnough = now - lastUpdate in 0 until YTDLP_UPDATE_INTERVAL_MS

        if (!force && (ytdlpUpdatedThisProcess || freshEnough)) {
            return@withLock null
        }

        onProgress(0f, if (force) "Refreshing yt-dlp before retry…" else "Checking for yt-dlp updates…")
        return@withLock try {
            YoutubeDL.getInstance().updateYoutubeDL(
                context,
                YoutubeDL.UpdateChannel._NIGHTLY,
            )
            ytdlpUpdatedThisProcess = true
            downloaderPreferences.edit()
                .putLong(PREF_LAST_YTDLP_UPDATE, System.currentTimeMillis())
                .apply()
            val version = runCatching { YoutubeDL.getInstance().versionName(context) }.getOrNull()
            onProgress(
                0f,
                if (version.isNullOrBlank()) "yt-dlp ready" else "yt-dlp $version ready",
            )
            null
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            t
        }
    }

    private fun compactYtDlpStatus(line: String, progress: Float): String {
        val lower = line.lowercase()
        return when {
            "[extractaudio]" in lower || "destination:" in lower && ".flac" in lower ->
                "Converting to FLAC…"
            "[metadata]" in lower || "adding metadata" in lower ->
                "Writing metadata…"
            "[download]" in lower || progress > 0f ->
                "Downloading best available audio…"
            else -> "Preparing audio…"
        }
    }

    private fun looksLikeYoutubeProtocolFailure(t: Throwable): Boolean {
        val text = buildString {
            append(t.message.orEmpty())
            append('\n')
            append(t.cause?.message.orEmpty())
        }.lowercase()
        return YouTubeAudio.needsUpdate(text)
    }

    private fun friendlyYoutubeFailure(t: Throwable): HarmonyDownloadException {
        val technical = t.stackTraceToString().take(MAX_TECHNICAL_DETAILS)
        return HarmonyDownloadException(
            userMessage = YouTubeAudio.failureMessage(technical),
            technicalDetails = technical,
            cause = t,
        )
    }

    /**
     * Publish a completed engine download through Harmony's one shared storage path.
     * The source remains in app-private staging until MediaStore/SAF has accepted it.
     */
    suspend fun publishStagedFlac(tempFile: File, suggestedFileName: String, subfolders: List<String> = emptyList()): ConvertedFlac =
        withContext(Dispatchers.IO) {
            val requestedName = sanitizeFileName(suggestedFileName).let {
                if (it.endsWith(".flac", ignoreCase = true)) it else "$it.flac"
            }
            try {
                val destination = publishFlac(tempFile, requestedName, AlbumFiles.folders(subfolders))
                val size = context.contentResolver.openAssetFileDescriptor(destination, "r")
                    ?.use { it.length }
                    ?.takeIf { it >= 0L }
                    ?: tempFile.length()
                ConvertedFlac(destination, requestedName, size)
            } finally {
                StagedFlacTags.forget(tempFile)
                runCatching { SpotiFlacStaging.discardHandedOff(tempFile) }
            }
        }

    /**
     * Saves a song's Dolby version where the library scan leaves it out
     * (DolbyFolders): "Music/Harmony/Dolby Atmos/<artist>/<album>", or a
     * "Harmony Dolby Atmos" folder inside the chosen download folder. It is
     * reached through its song, so it is never listed twice.
     */
    suspend fun publishStagedDolby(tempFile: File, suggestedFileName: String, subfolders: List<String> = emptyList()): ConvertedFlac =
        withContext(Dispatchers.IO) {
            val requestedName = sanitizeFileName(suggestedFileName).let {
                if (it.endsWith(".m4a", ignoreCase = true)) it else "$it.m4a"
            }
            try {
                val folders = AlbumFiles.folders(subfolders)
                val customFolder = selectedDownloadFolderUri()
                val destination = if (customFolder == null) {
                    publishAudioToMediaStore(
                        tempFile, requestedName, "audio/mp4", "Dolby Atmos", folders,
                        base = "${Environment.DIRECTORY_MUSIC}/${DolbyFolders.MEDIA_STORE_PARENT}/${DolbyFolders.MEDIA_STORE_NAME}",
                    )
                } else {
                    publishAudioToTree(tempFile, requestedName, "audio/mp4", "Dolby Atmos", customFolder, listOf(DolbyFolders.TREE_NAME) + folders)
                }
                val size = context.contentResolver.openAssetFileDescriptor(destination, "r")
                    ?.use { it.length }
                    ?.takeIf { it >= 0L }
                    ?: tempFile.length()
                ConvertedFlac(destination, requestedName, size)
            } finally {
                runCatching { SpotiFlacStaging.discardHandedOff(tempFile) }
            }
        }

    /**
     * Saves a Dolby Atmos file as a song of its own (Downloads' Dolby Atmos mode):
     * in the download folder, where the library scan lists it like any song.
     */
    suspend fun publishStagedAtmos(tempFile: File, suggestedFileName: String, subfolders: List<String> = emptyList()): ConvertedFlac =
        withContext(Dispatchers.IO) {
            val requestedName = sanitizeFileName(suggestedFileName).let {
                if (it.endsWith(".m4a", ignoreCase = true)) it else "$it.m4a"
            }
            try {
                val destination = publishAudio(tempFile, requestedName, "audio/mp4", "Dolby Atmos", AlbumFiles.folders(subfolders))
                val size = context.contentResolver.openAssetFileDescriptor(destination, "r")
                    ?.use { it.length }
                    ?.takeIf { it >= 0L }
                    ?: tempFile.length()
                ConvertedFlac(destination, requestedName, size)
            } finally {
                runCatching { SpotiFlacStaging.discardHandedOff(tempFile) }
            }
        }

    /** Publish a locally encoded SpotiFLAC MP3 through the same download folder. */
    suspend fun publishStagedMp3(tempFile: File, suggestedFileName: String, subfolders: List<String> = emptyList()): ConvertedFlac =
        withContext(Dispatchers.IO) {
            val requestedName = sanitizeFileName(suggestedFileName).let {
                if (it.endsWith(".mp3", ignoreCase = true)) it else "$it.mp3"
            }
            try {
                val destination = publishAudio(tempFile, requestedName, "audio/mpeg", "MP3", AlbumFiles.folders(subfolders))
                val size = context.contentResolver.openAssetFileDescriptor(destination, "r")
                    ?.use { it.length }
                    ?.takeIf { it >= 0L }
                    ?: tempFile.length()
                ConvertedFlac(destination, requestedName, size)
            } finally {
                runCatching { SpotiFlacStaging.discardHandedOff(tempFile) }
            }
        }

    /** Saves an online mix's YouTube song (AAC in M4A) through the same download folder. */
    suspend fun publishStagedM4a(tempFile: File, suggestedFileName: String): ConvertedFlac = withContext(Dispatchers.IO) {
        val name = sanitizeFileName(suggestedFileName) + ".m4a"
        ConvertedFlac(publishAudio(tempFile, name, "audio/mp4", "M4A", emptyList()), name, tempFile.length())
    }

    suspend fun validateStagedMp3(file: File): StagedAudioInfo = withContext(Dispatchers.IO) {
        val containerError = verifyMp3Container(file)
        if (containerError != null) {
            throw HarmonyDownloadException(
                userMessage = "The generated MP3 did not pass Harmony's MPEG container check.",
                technicalDetails = containerError,
            )
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0L }
                ?: throw HarmonyDownloadException("Android could not determine the generated MP3 duration.")
            StagedAudioInfo(
                codec = "MP3",
                bitDepth = null,
                sampleRateHz = null,
                durationMs = durationMs,
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Validate an app-private staged FLAC before it is allowed into MediaStore/SAF.
     *
     * v1.6.8 deliberately does NOT use Android's OEM MediaExtractor MIME report as
     * the authority for a native FLAC file. Some device media parsers can expose a
     * valid fLaC stream with a generic/unknown audio MIME, which caused Harmony to
     * reject files that its own Media3/ExoPlayer playback stack can read.
     *
     * Instead we validate the FLAC container itself: marker, mandatory STREAMINFO,
     * plausible stream parameters, bounded metadata blocks, and every audio
     * frame's own checksum (FlacFrameCheck). Duration is derived from STREAMINFO whenever totalSamples is
     * present; Android's metadata retriever is only a fallback for the legal
     * totalSamples=0 (unknown duration) case.
     */
    suspend fun validateStagedFlac(file: File): StagedAudioInfo = withContext(Dispatchers.IO) {
        if (!file.isFile || file.length() <= 0L) {
            throw HarmonyDownloadException("The downloaded file is empty or missing.")
        }

        val structural = parseNativeFlacStructure(file)
        FlacFrameCheck.damage(file)?.let { damage ->
            throw HarmonyDownloadException("The downloaded FLAC is damaged, so it was not saved.", technicalDetails = damage)
        }
        val durationMs = structural.durationMs ?: run {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull()
                    ?.takeIf { it > 0L }
                    ?: throw HarmonyDownloadException(
                        "The FLAC container is structurally valid, but its duration could not be determined.",
                    )
            } catch (e: CancellationException) {
                throw e
            } catch (t: HarmonyDownloadException) {
                throw t
            } catch (t: Throwable) {
                throw HarmonyDownloadException(
                    userMessage = "The FLAC container is structurally valid, but Android could not read its duration.",
                    technicalDetails = t.stackTraceToString().take(MAX_TECHNICAL_DETAILS),
                    cause = t,
                )
            } finally {
                runCatching { retriever.release() }
            }
        }

        StagedAudioInfo(
            codec = "FLAC",
            bitDepth = structural.bitDepth,
            sampleRateHz = structural.sampleRateHz,
            durationMs = durationMs,
        )
    }

    private data class NativeFlacStructure(
        val bitDepth: Int,
        val sampleRateHz: Int,
        val channels: Int,
        val totalSamples: Long,
        val durationMs: Long?,
    )

    /**
     * Minimal native FLAC parser used as a device-independent trust boundary.
     * This intentionally validates structure instead of trusting a filename or
     * Android codec MIME classification.
     */
    private fun parseNativeFlacStructure(file: File): NativeFlacStructure {
        val fileLength = file.length()
        if (fileLength < 44L) {
            throw HarmonyDownloadException("The downloaded FLAC is too small to contain STREAMINFO and audio frames.")
        }

        try {
            RandomAccessFile(file, "r").use { raf ->
                val signature = ByteArray(4)
                raf.readFully(signature)
                if (!signature.contentEquals(byteArrayOf(0x66, 0x4C, 0x61, 0x43))) {
                    throw HarmonyDownloadException("The downloaded file is not a valid native FLAC container.")
                }

                var firstBlock = true
                var sawLastMetadataBlock = false
                var sampleRateHz = 0
                var channels = 0
                var bitDepth = 0
                var totalSamples = 0L

                while (!sawLastMetadataBlock) {
                    if (raf.filePointer + 4L > fileLength) {
                        throw HarmonyDownloadException("The FLAC metadata header is truncated.")
                    }

                    val blockHeader = raf.readUnsignedByte()
                    sawLastMetadataBlock = (blockHeader and 0x80) != 0
                    val blockType = blockHeader and 0x7F
                    val blockLength =
                        (raf.readUnsignedByte() shl 16) or
                            (raf.readUnsignedByte() shl 8) or
                            raf.readUnsignedByte()

                    if (blockType == 127) {
                        throw HarmonyDownloadException("The FLAC contains an invalid metadata block type.")
                    }
                    if (raf.filePointer + blockLength.toLong() > fileLength) {
                        throw HarmonyDownloadException("The FLAC metadata block extends beyond the end of the file.")
                    }

                    if (firstBlock) {
                        if (blockType != 0 || blockLength != 34) {
                            throw HarmonyDownloadException("The FLAC does not begin with the mandatory 34-byte STREAMINFO block.")
                        }

                        val streamInfo = ByteArray(34)
                        raf.readFully(streamInfo)

                        fun u16be(index: Int): Int =
                            ((streamInfo[index].toInt() and 0xFF) shl 8) or
                                (streamInfo[index + 1].toInt() and 0xFF)
                        fun u24be(index: Int): Int =
                            ((streamInfo[index].toInt() and 0xFF) shl 16) or
                                ((streamInfo[index + 1].toInt() and 0xFF) shl 8) or
                                (streamInfo[index + 2].toInt() and 0xFF)

                        val minBlockSize = u16be(0)
                        val maxBlockSize = u16be(2)
                        val minFrameSize = u24be(4)
                        val maxFrameSize = u24be(7)
                        val packed12 = streamInfo[12].toInt() and 0xFF
                        val packed13 = streamInfo[13].toInt() and 0xFF

                        sampleRateHz =
                            ((streamInfo[10].toInt() and 0xFF) shl 12) or
                                ((streamInfo[11].toInt() and 0xFF) shl 4) or
                                ((packed12 and 0xF0) ushr 4)
                        channels = ((packed12 and 0x0E) ushr 1) + 1
                        bitDepth = (((packed12 and 0x01) shl 4) or ((packed13 and 0xF0) ushr 4)) + 1
                        totalSamples =
                            ((packed13 and 0x0F).toLong() shl 32) or
                                ((streamInfo[14].toLong() and 0xFF) shl 24) or
                                ((streamInfo[15].toLong() and 0xFF) shl 16) or
                                ((streamInfo[16].toLong() and 0xFF) shl 8) or
                                (streamInfo[17].toLong() and 0xFF)

                        if (minBlockSize !in 16..65_535 || maxBlockSize !in 16..65_535 || minBlockSize > maxBlockSize) {
                            throw HarmonyDownloadException("The FLAC STREAMINFO block sizes are invalid.")
                        }
                        if (minFrameSize != 0 && maxFrameSize != 0 && minFrameSize > maxFrameSize) {
                            throw HarmonyDownloadException("The FLAC STREAMINFO frame sizes are invalid.")
                        }
                        if (sampleRateHz !in 1..655_350) {
                            throw HarmonyDownloadException("The FLAC STREAMINFO sample rate is invalid: $sampleRateHz Hz.")
                        }
                        if (channels !in 1..8) {
                            throw HarmonyDownloadException("The FLAC STREAMINFO channel count is invalid: $channels.")
                        }
                        if (bitDepth !in 4..32) {
                            throw HarmonyDownloadException("The FLAC STREAMINFO bit depth is invalid: $bitDepth-bit.")
                        }
                    } else {
                        raf.seek(raf.filePointer + blockLength.toLong())
                    }

                    firstBlock = false
                }

                // A native FLAC metadata chain must be followed by at least one
                // audio frame. Check the fixed 14-bit FLAC sync code plus the
                // reserved bit, while allowing either blocking strategy bit.
                if (raf.filePointer + 2L > fileLength) {
                    throw HarmonyDownloadException("The FLAC contains metadata but no audio frames.")
                }
                val frame0 = raf.readUnsignedByte()
                val frame1 = raf.readUnsignedByte()
                if (frame0 != 0xFF || (frame1 and 0xFE) != 0xF8) {
                    throw HarmonyDownloadException("The FLAC audio frame sync marker is invalid.")
                }

                val durationMs = if (totalSamples > 0L) {
                    ((totalSamples * 1000L) / sampleRateHz.toLong()).takeIf { it > 0L }
                } else {
                    null
                }

                return NativeFlacStructure(
                    bitDepth = bitDepth,
                    sampleRateHz = sampleRateHz,
                    channels = channels,
                    totalSamples = totalSamples,
                    durationMs = durationMs,
                )
            }
        } catch (t: HarmonyDownloadException) {
            throw t
        } catch (t: Throwable) {
            throw HarmonyDownloadException(
                userMessage = "Harmony could not parse the downloaded native FLAC container.",
                technicalDetails = t.stackTraceToString().take(MAX_TECHNICAL_DETAILS),
                cause = t,
            )
        }
    }

    /**
     * Final identity guard for SpotiFLAC. Container validity alone is not enough:
     * a provider can return a perfectly valid audio file for the wrong song. Compare
     * embedded title/artist and duration with the metadata result explicitly
     * selected by the user before the file is published to the library.
     */
    suspend fun validateSpotiFlacIdentity(
        file: File,
        expected: IdentifiedTrack,
        validatedDurationMs: Long,
    ) = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            // Embedded title/artist are a useful identity signal, but they are not
            // allowed to make a structurally valid audio file fail just because an
            // OEM metadata parser cannot expose Vorbis comments on a given device.
            // A song tagged as it is saved (StagedFlacTags) is checked against the
            // tags it will have, as one tagged in staging was.
            val pending = StagedFlacTags.peek(file)?.tags
            val embeddedIdentity = if (pending != null) pending.title to pending.artist else runCatching {
                retriever.setDataSource(file.absolutePath)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim() to
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
            }.getOrElse { "" to "" }
            val actualTitle = embeddedIdentity.first
            val actualArtist = embeddedIdentity.second

            if (actualTitle.isNotBlank() && expected.title.isNotBlank()) {
                val titleScore = fuzzyTextScore(expected.title, actualTitle)
                if (titleScore < 68) {
                    throw HarmonyDownloadException(
                        userMessage = "The provider returned a different track title. Harmony refused to import the audio file.",
                        technicalDetails = "Expected title='${expected.title}', actual title='$actualTitle', similarity=$titleScore%",
                    )
                }
            }

            if (actualArtist.isNotBlank() && expected.artist.isNotBlank()) {
                val artistScore = fuzzyTextScore(expected.artist, actualArtist)
                if (artistScore < 52) {
                    throw HarmonyDownloadException(
                        userMessage = "The provider returned a different artist. Harmony refused to import the audio file.",
                        technicalDetails = "Expected artist='${expected.artist}', actual artist='$actualArtist', similarity=$artistScore%",
                    )
                }
            }

            if (expected.durationMs > 0L && validatedDurationMs > 0L) {
                val difference = kotlin.math.abs(expected.durationMs - validatedDurationMs)
                val tolerance = maxOf(12_000L, (expected.durationMs * 8L) / 100L)
                if (difference > tolerance) {
                    throw HarmonyDownloadException(
                        userMessage = "The downloaded audio duration does not match the selected track. Harmony refused to import it.",
                        technicalDetails = "Expected duration=${expected.durationMs}ms, actual=${validatedDurationMs}ms, tolerance=${tolerance}ms",
                    )
                }
            }
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Backwards-compatible Soulseek entry point; network logic stays untouched. */
    suspend fun publishSoulseekFlac(downloaded: SoulseekDownloadedFile): ConvertedFlac =
        publishStagedFlac(downloaded.tempFile, downloaded.suggestedFileName)

    private fun publishAudio(
        source: File,
        requestedName: String,
        mimeType: String,
        formatLabel: String,
        subfolders: List<String> = emptyList(),
    ): Uri {
        val customFolder = selectedDownloadFolderUri()
        return if (customFolder == null) {
            publishAudioToMediaStore(source, requestedName, mimeType, formatLabel, subfolders)
        } else {
            publishAudioToTree(source, requestedName, mimeType, formatLabel, customFolder, subfolders)
        }
    }

    /**
     * The folder [subfolders] (already safe names, see [AlbumFiles.folders])
     * inside the chosen download folder, made where missing; the folder
     * itself when there are none.
     */
    private fun treeFolder(treeUri: Uri, subfolders: List<String>): Uri {
        val resolver = context.contentResolver
        var parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        for (name in subfolders) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getDocumentId(parent))
            val existing = resolver.query(
                children,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
                null, null, null,
            )?.use { cursor ->
                var found: String? = null
                while (found == null && cursor.moveToNext()) {
                    if (cursor.getString(1) == name && cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) found = cursor.getString(0)
                }
                found
            }
            parent = if (existing != null) DocumentsContract.buildDocumentUriUsingTree(treeUri, existing)
            else DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
                ?: throw HarmonyDownloadException(
                    userMessage = "Android couldn't create the album folder in the selected folder.",
                    technicalDetails = "createDocument(dir) returned null under $treeUri",
                )
        }
        return parent
    }

    private fun publishAudioToTree(
        source: File,
        requestedName: String,
        mimeType: String,
        formatLabel: String,
        treeUri: Uri,
        subfolders: List<String> = emptyList(),
    ): Uri {
        val resolver = context.contentResolver
        val hasWritePermission = resolver.persistedUriPermissions.any { permission ->
            permission.uri == treeUri && permission.isWritePermission
        }
        if (!hasWritePermission) {
            throw HarmonyDownloadException(
                userMessage = "The selected download folder is no longer available. Choose the folder again and retry.",
                technicalDetails = "Persisted SAF write permission is missing for $treeUri",
            )
        }
        val parentDocumentUri = treeFolder(treeUri, subfolders)
        val destination = DocumentsContract.createDocument(
            resolver,
            parentDocumentUri,
            mimeType,
            requestedName,
        ) ?: throw HarmonyDownloadException(
            userMessage = "Android couldn't create the $formatLabel file in the selected folder.",
            technicalDetails = "DocumentsContract.createDocument returned null for $treeUri",
        )
        try {
            resolver.openOutputStream(destination, "w")?.use { output ->
                source.inputStream().buffered().use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Android couldn't open the selected folder for writing.")
            return destination
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, destination) }
            throw HarmonyDownloadException(
                userMessage = "Harmony couldn't save the $formatLabel file in the selected folder.",
                technicalDetails = t.stackTraceToString().take(MAX_TECHNICAL_DETAILS),
                cause = t,
            )
        }
    }

    private fun publishAudioToMediaStore(
        source: File,
        requestedName: String,
        mimeType: String,
        formatLabel: String,
        subfolders: List<String> = emptyList(),
        base: String = "${Environment.DIRECTORY_MUSIC}/Harmony/Downloads",
    ): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, requestedName)
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
            put(MediaStore.Audio.Media.RELATIVE_PATH, AlbumFiles.relativePath(base, subfolders))
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Android couldn't create the $formatLabel file in MediaStore.")
        try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().buffered().use { input -> input.copyTo(output) }
            } ?: throw IllegalStateException("Android couldn't open the $formatLabel destination.")
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) > 0) { "Android could not finish saving this file." }
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    // -- "Send to phone": songs from a paired computer --------------------------------

    /** Where songs sent from a computer are saved, for the phone's first-time explanation. */
    fun transferFolderLabel(): String =
        if (selectedDownloadFolderUri() == null) "Music/Harmony/From PC" else downloadFolderLabel()

    /**
     * Saves a verified file sent from a computer, under [requestedName], in the
     * download folder the user chose or else Music/Harmony/From PC (MediaStore,
     * written while pending so nothing sees half a file). Idempotent: if a file
     * with that name, size and content ([partialHash], the library's hash) is
     * already there (a save cut short before it was recorded), that one is
     * returned instead of a second copy. Errors come as TransferFailure with a
     * reason the computer shows.
     */
    fun publishFromComputer(source: File, requestedName: String, mimeType: String, partialHash: String): Uri {
        val name = sanitizeFileName(requestedName)
        val resolver = context.contentResolver
        val tree = selectedDownloadFolderUri()
        try {
            if (tree != null) {
                if (resolver.persistedUriPermissions.none { it.uri == tree && it.isWritePermission }) {
                    throw com.harmony.core.remote.transfer.TransferFailure(
                        com.harmony.core.remote.transfer.FailReason.PERMISSION,
                        "The download folder chosen on the phone is no longer available. Choose it again in Settings › Adding music › Where music is saved.",
                    )
                }
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                existingInTree(tree, name, source.length(), partialHash)?.let { return it }
                val destination = DocumentsContract.createDocument(resolver, parent, mimeType, name)
                    ?: throw com.harmony.core.remote.transfer.TransferFailure(com.harmony.core.remote.transfer.FailReason.PERMISSION, "Android couldn't create the file in the chosen folder.")
                try {
                    resolver.openOutputStream(destination, "w")?.use { out -> source.inputStream().buffered().use { it.copyTo(out) } }
                        ?: throw IllegalStateException("the chosen folder can't be written")
                    return destination
                } catch (t: Throwable) {
                    runCatching { DocumentsContract.deleteDocument(resolver, destination) }
                    throw t
                }
            }
            existingInMediaStore(name, source.length(), partialHash)?.let { return it }
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, name)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, FROM_PC_PATH)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw com.harmony.core.remote.transfer.TransferFailure(com.harmony.core.remote.transfer.FailReason.PERMISSION, "Android didn't let Harmony create the file in Music.")
            try {
                resolver.openOutputStream(uri, "w")?.use { out -> source.inputStream().buffered().use { it.copyTo(out) } }
                    ?: throw IllegalStateException("the file in Music can't be written")
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                check(resolver.update(uri, values, null, null) > 0) { "Android could not finish saving this file." }
                return uri
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } catch (f: com.harmony.core.remote.transfer.TransferFailure) {
            throw f
        } catch (e: SecurityException) {
            throw com.harmony.core.remote.transfer.TransferFailure(com.harmony.core.remote.transfer.FailReason.PERMISSION, "Harmony isn't allowed to write to the music folder.", e)
        } catch (e: Exception) {
            if (com.harmony.core.remote.transfer.TransferRunner.isNoSpace(e)) {
                throw com.harmony.core.remote.transfer.TransferFailure(com.harmony.core.remote.transfer.FailReason.NO_SPACE, "The phone's storage is full.", e)
            }
            throw com.harmony.core.remote.transfer.TransferFailure(com.harmony.core.remote.transfer.FailReason.OTHER, "Couldn't save the file: ${e.message}", e)
        }
    }

    /** Whether [uri], saved earlier, can still be opened. */
    fun stillReadable(uri: String): Boolean = runCatching {
        context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { it.statSize >= 0 } ?: false
    }.getOrDefault(false)

    private fun sameContent(uri: Uri, partialHash: String, size: Long): Boolean = runCatching {
        context.contentResolver.openInputStream(uri).use { com.harmony.core.model.PartialHash.of(it, size) } == partialHash
    }.getOrDefault(false)

    private fun existingInMediaStore(name: String, size: Long, partialHash: String): Uri? = runCatching {
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID),
            "${MediaStore.Audio.Media.RELATIVE_PATH} = ? AND ${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.SIZE} = ?",
            arrayOf(FROM_PC_PATH, name, size.toString()),
            null,
        )?.use { c ->
            generateSequence { if (c.moveToNext()) c.getLong(0) else null }
                .map { android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it) }
                .firstOrNull { sameContent(it, partialHash, size) }
        }
    }.getOrNull()

    private fun existingInTree(tree: Uri, name: String, size: Long, partialHash: String): Uri? = runCatching {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE),
            null, null, null,
        )?.use { c ->
            generateSequence { if (c.moveToNext()) Triple(c.getString(0), c.getString(1), c.getLong(2)) else null }
                .filter { (_, n, s) -> n == name && s == size }
                .map { (id, _, _) -> DocumentsContract.buildDocumentUriUsingTree(tree, id) }
                .firstOrNull { sameContent(it, partialHash, size) }
        }
    }.getOrNull()

    private fun verifyMp3Container(file: File): String? {
        if (!file.isFile || file.length() < 128L) return "file is too small for MP3"
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val prefix = ByteArray(minOf(10L, file.length()).toInt())
                val prefixRead = raf.read(prefix)
                if (prefixRead <= 0) return@use "could not read MP3 header"

                var audioStart = 0L
                if (
                    prefixRead >= 10 && prefix[0] == 'I'.code.toByte() &&
                    prefix[1] == 'D'.code.toByte() && prefix[2] == '3'.code.toByte()
                ) {
                    val tagSize = ((prefix[6].toInt() and 0x7F) shl 21) or
                        ((prefix[7].toInt() and 0x7F) shl 14) or
                        ((prefix[8].toInt() and 0x7F) shl 7) or
                        (prefix[9].toInt() and 0x7F)
                    audioStart = 10L + tagSize.toLong()
                    if (audioStart >= file.length()) return@use "ID3 tag claims to be larger than the file"
                }

                raf.seek(audioStart)
                val probeSize = minOf(file.length() - audioStart, 64L * 1024L).toInt()
                if (probeSize < 4) return@use "MP3 audio payload is too small"
                val bytes = ByteArray(probeSize)
                val read = raf.read(bytes)
                if (read <= 0) return@use "could not read MP3 audio payload"

                var offset = 0
                var scanned = 0
                while (offset + 4 <= read && scanned < 8_192) {
                    val b0 = bytes[offset].toInt() and 0xFF
                    val b1 = bytes[offset + 1].toInt() and 0xFF
                    val b2 = bytes[offset + 2].toInt() and 0xFF
                    val valid = b0 == 0xFF && b1 and 0xE0 == 0xE0 &&
                        b1 and 0x18 != 0x08 && b1 and 0x06 != 0x00 &&
                        ((b2 and 0xF0) ushr 4).let { it != 0x00 && it != 0x0F } &&
                        b2 and 0x0C != 0x0C
                    if (valid) return@use null
                    offset++
                    scanned++
                }
                "no legal MPEG audio frame was found"
            }
        }.getOrElse { "could not validate MP3 container: ${it.message ?: it::class.java.simpleName}" }
    }

    /**
     * [source] into the library: tagged on the way when its download left its
     * tags for this (StagedFlacTags), so the song is written once; as it is
     * otherwise, or when it cannot be tagged.
     */
    private fun writeStagedFlac(source: File, output: OutputStream) {
        val tagged = StagedFlacTags.peek(source)?.let { pending ->
            runCatching { FlacMetadataWriter.prepare(source, pending.tags, pending.artwork) }.getOrNull()
        }
        if (tagged != null) {
            tagged.writeTo(output)
        } else {
            source.inputStream().buffered().use { input -> input.copyTo(output) }
        }
    }

    private fun publishFlac(source: File, requestedName: String, subfolders: List<String> = emptyList()): Uri {
        val customFolder = selectedDownloadFolderUri()
        return if (customFolder == null) {
            publishFlacToMediaStore(source, requestedName, subfolders)
        } else {
            publishFlacToTree(source, requestedName, customFolder, subfolders)
        }
    }

    private fun publishFlacToTree(source: File, requestedName: String, treeUri: Uri, subfolders: List<String> = emptyList()): Uri {
        val resolver = context.contentResolver
        val hasWritePermission = resolver.persistedUriPermissions.any { permission ->
            permission.uri == treeUri && permission.isWritePermission
        }
        if (!hasWritePermission) {
            throw HarmonyDownloadException(
                userMessage = "The selected download folder is no longer available. Choose the folder again and retry.",
                technicalDetails = "Persisted SAF write permission is missing for $treeUri",
            )
        }

        val parentDocumentUri = treeFolder(treeUri, subfolders)
        val destination = DocumentsContract.createDocument(
            resolver,
            parentDocumentUri,
            "audio/flac",
            requestedName,
        ) ?: throw HarmonyDownloadException(
            userMessage = "Android couldn't create the FLAC in the selected folder.",
            technicalDetails = "DocumentsContract.createDocument returned null for $treeUri",
        )

        try {
            resolver.openOutputStream(destination, "w")?.use { output ->
                writeStagedFlac(source, output)
            } ?: throw IllegalStateException("Android couldn't open the selected folder for writing.")
            return destination
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, destination) }
            throw HarmonyDownloadException(
                userMessage = "Harmony couldn't save the FLAC in the selected folder.",
                technicalDetails = t.stackTraceToString().take(MAX_TECHNICAL_DETAILS),
                cause = t,
            )
        }
    }

    private fun publishFlacToMediaStore(source: File, requestedName: String, subfolders: List<String> = emptyList()): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, requestedName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/flac")
            put(
                MediaStore.Audio.Media.RELATIVE_PATH,
                AlbumFiles.relativePath("${Environment.DIRECTORY_MUSIC}/Harmony/Downloads", subfolders),
            )
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Android couldn't create the FLAC in MediaStore.")

        try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                writeStagedFlac(source, output)
            } ?: throw IllegalStateException("Android couldn't open the FLAC destination.")

            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) > 0) { "Android could not finish saving this file." }
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    suspend fun downloadDirectFlac(
        url: String,
        preferredBaseName: String,
        onProgress: (progressPercent: Float, statusLine: String) -> Unit,
    ): ConvertedFlac = withContext(Dispatchers.IO) {
        val fileName = sanitizeFileName(preferredBaseName).let {
            if (it.endsWith(".flac", ignoreCase = true)) it else "$it.flac"
        }
        val tempDir = File(context.cacheDir, "harmony-direct/${UUID.randomUUID()}").apply { mkdirs() }
        val tempFile = File(tempDir, fileName)
        // A pasted link: each hop must be public HTTPS (no phone-local or private-network addresses).
        val connection = SpotiFlacUrlSafety.openPublicHttps(url) {
            connectTimeout = 15_000
            readTimeout = 30_000
            requestMethod = "GET"
            setRequestProperty("Accept", "audio/flac, audio/x-flac, application/octet-stream, */*")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "Harmony/1.0 Android")
        }

        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalArgumentException("The server rejected the FLAC download (HTTP $code).")
            }
            val total = connection.contentLengthLong
            BufferedInputStream(connection.inputStream).use { input ->
                tempFile.outputStream().buffered().use { output ->
                    val header = ByteArray(4)
                    var headerRead = 0
                    while (headerRead < header.size) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val n = input.read(header, headerRead, header.size - headerRead)
                        if (n <= 0) break
                        headerRead += n
                    }
                    if (headerRead < 4 ||
                        header[0] != 'f'.code.toByte() ||
                        header[1] != 'L'.code.toByte() ||
                        header[2] != 'a'.code.toByte() ||
                        header[3] != 'C'.code.toByte()
                    ) {
                        throw IllegalArgumentException("That URL did not return a real FLAC file.")
                    }
                    output.write(header)
                    var downloaded = headerRead.toLong()
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n <= 0) break
                        output.write(buffer, 0, n)
                        downloaded += n
                        val percent = if (total > 0L) {
                            (downloaded * 98f / total).coerceIn(1f, 98f)
                        } else {
                            50f
                        }
                        onProgress(percent, "Downloading FLAC…")
                    }
                    if (total > 0 && downloaded != total) throw java.io.IOException("The FLAC download was incomplete. Try again.")
                }
            }

            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            validateStagedFlac(tempFile)
            onProgress(99f, "Saving FLAC to selected folder…")
            val destination = publishFlac(tempFile, fileName)
            val size = context.contentResolver.openAssetFileDescriptor(destination, "r")
                ?.use { it.length }
                ?.takeIf { it >= 0L }
                ?: tempFile.length()
            onProgress(100f, "FLAC download complete")
            ConvertedFlac(destination, fileName, size)
        } finally {
            connection.disconnect()
            tempDir.deleteRecursively()
        }
    }

    /**
     * Advanced path for an already-existing direct FLAC URL. Verifies the
     * fLaC marker first so HTML/error pages aren't saved as .flac files.
     */
    suspend fun validateFlacUrl(rawUrl: String): ValidatedFlac = withContext(Dispatchers.IO) {
        val uri = Uri.parse(rawUrl.trim())
        // Android blocks plain http anyway; say so up front instead of failing on connect.
        require(uri.scheme.equals("https", ignoreCase = true)) {
            "The download link must start with https://."
        }

        val connection = SpotiFlacUrlSafety.openPublicHttps(uri.toString()) {
            connectTimeout = 12_000
            readTimeout = 12_000
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=0-31")
            setRequestProperty("Accept", "audio/flac, audio/x-flac, application/octet-stream, */*")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "Harmony/1.0 Android")
        }

        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalArgumentException("The server rejected the FLAC link (HTTP $code).")
            }

            val header = ByteArray(4)
            BufferedInputStream(connection.inputStream).use { input ->
                var read = 0
                while (read < header.size) {
                    val n = input.read(header, read, header.size - read)
                    if (n <= 0) break
                    read += n
                }
                if (read < 4 ||
                    header[0] != 'f'.code.toByte() ||
                    header[1] != 'L'.code.toByte() ||
                    header[2] != 'a'.code.toByte() ||
                    header[3] != 'C'.code.toByte()
                ) {
                    throw IllegalArgumentException("That URL did not return a real FLAC file.")
                }
            }

            ValidatedFlac(
                finalUrl = connection.url.toString(),
                suggestedFileName = fileNameFromHeaders(connection),
                contentType = connection.contentType,
            )
        } finally {
            connection.disconnect()
        }
    }

    fun enqueueFlac(url: String, preferredBaseName: String): Long {
        val fileName = sanitizeFileName(preferredBaseName).let {
            if (it.endsWith(".flac", ignoreCase = true)) it else "$it.flac"
        }
        val request = DownloadManager.Request(Uri.parse(url))
            .setTitle(fileName.removeSuffix(".flac"))
            .setDescription("Downloading lossless audio to Harmony")
            .setMimeType("audio/flac")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
            .setAllowedOverRoaming(false)
            .setDestinationInExternalPublicDir(
                Environment.DIRECTORY_MUSIC,
                "Harmony/Downloads/$fileName",
            )
            .apply {
                @Suppress("DEPRECATION")
                allowScanningByMediaScanner()
            }
        return downloadManager.enqueue(request)
    }

    fun queryDownload(id: Long): HarmonyDownloadProgress? {
        val query = DownloadManager.Query().setFilterById(id)
        downloadManager.query(query)?.use { cursor ->
            if (!cursor.moveToFirst()) return null

            fun long(column: String): Long {
                val index = cursor.getColumnIndex(column)
                return if (index >= 0) cursor.getLong(index) else 0L
            }

            val status = when (long(DownloadManager.COLUMN_STATUS).toInt()) {
                DownloadManager.STATUS_PENDING -> HarmonyDownloadStatus.PENDING
                DownloadManager.STATUS_RUNNING -> HarmonyDownloadStatus.RUNNING
                DownloadManager.STATUS_PAUSED -> HarmonyDownloadStatus.PAUSED
                DownloadManager.STATUS_SUCCESSFUL -> HarmonyDownloadStatus.SUCCESSFUL
                DownloadManager.STATUS_FAILED -> HarmonyDownloadStatus.FAILED
                else -> HarmonyDownloadStatus.PENDING
            }

            return HarmonyDownloadProgress(
                id = id,
                status = status,
                downloadedBytes = long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                totalBytes = long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                reason = long(DownloadManager.COLUMN_REASON).toInt(),
                localUri = downloadManager.getUriForDownloadedFile(id),
            )
        }
        return null
    }

    fun displayNameForDownloadedUri(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) return cursor.getString(index)
                }
            }
        return null
    }

    private fun looksLikeYouTubeUrl(value: String): Boolean {
        val host = runCatching { Uri.parse(value).host.orEmpty().lowercase() }.getOrDefault("")
        return host == "youtu.be" || host.endsWith("youtube.com") || host.endsWith("youtube-nocookie.com")
    }

    private fun parseFreeText(text: String): IdentifiedTrack {
        val parts = text.split(" - ", limit = 2)
        return if (parts.size == 2) {
            IdentifiedTrack(
                artist = parts[0].trim(),
                title = parts[1].trim(),
                sourceTitle = text,
            )
        } else {
            IdentifiedTrack(artist = "", title = text.trim(), sourceTitle = text)
        }
    }

    private fun parseYouTubeMetadata(
        sourceTitle: String,
        author: String,
        thumbnailUrl: String?,
    ): IdentifiedTrack {
        val topicArtist = author.removeSuffix(" - Topic").trim()
        val cleanedTitle = cleanVideoDecorations(sourceTitle)
        val split = cleanedTitle.split(" - ", limit = 2)

        val (artist, title) = when {
            author.endsWith(" - Topic") -> topicArtist to cleanedTitle
            split.size == 2 -> split[0].trim() to split[1].trim()
            topicArtist.isNotBlank() -> topicArtist to cleanedTitle
            else -> "" to cleanedTitle
        }

        return IdentifiedTrack(
            artist = artist,
            title = title.ifBlank { sourceTitle },
            sourceTitle = sourceTitle,
            thumbnailUrl = thumbnailUrl,
        )
    }

    private fun cleanVideoDecorations(value: String): String {
        var result = value.trim()
        val decoration = Regex(
            pattern = "\\s*[\\[(](?:official\\s+(?:music\\s+)?video|official\\s+audio|audio|lyrics?|lyric\\s+video|visuali[sz]er|music\\s+video)[^\\])]*[\\])]\\s*",
            option = RegexOption.IGNORE_CASE,
        )
        result = result.replace(decoration, " ").replace(Regex("\\s{2,}"), " ").trim()
        return result
    }

    private fun fileNameFromHeaders(connection: HttpURLConnection): String? {
        val disposition = connection.getHeaderField("Content-Disposition").orEmpty()
        val fromDisposition = Regex("filename\\*?=(?:UTF-8''|\\\")?([^;\\\"]+)", RegexOption.IGNORE_CASE)
            .find(disposition)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { Uri.decode(it.trim()) }
            ?.takeIf { it.isNotBlank() }
        if (fromDisposition != null) return fromDisposition
        return Uri.parse(connection.url.toString()).lastPathSegment
            ?.takeIf { it.endsWith(".flac", ignoreCase = true) }
    }

    private fun sanitizeFileName(value: String): String = value
        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
        .replace(Regex("\\s{2,}"), " ")
        .trim()
        .trim('.')
        .take(180)
        .ifBlank { "Harmony download" }

    private companion object {
        /** Where songs sent from a computer go when no download folder was chosen. */
        val FROM_PC_PATH = "${Environment.DIRECTORY_MUSIC}/Harmony/From PC/"
        const val SPOTIFLAC_MIN_QUERY_CHARS = 3
        const val SPOTIFLAC_MAX_QUERY_LENGTH = 160
        /** Longest the Deezer details for a selected result may hold up the selection. */
        const val RESOLVE_TIMEOUT_MS = 8_000L
        const val PREF_LAST_YTDLP_UPDATE = "last_ytdlp_nightly_update_ms"
        const val PREF_DOWNLOAD_FOLDER_URI = "download_folder_uri"
        const val PREF_DOWNLOAD_FOLDER_LABEL = "download_folder_label"
        const val PREF_LAST_DOWNLOAD_SOURCE = "last_download_source"
        const val YTDLP_UPDATE_INTERVAL_MS = 12L * 60L * 60L * 1000L
        const val MAX_TECHNICAL_DETAILS = 8_000
        const val YOUTUBE_SOURCE_NAME = "harmony-youtube-source"
        const val MIX_WORK = "mix-"
        const val MIX_WORK_KEPT_MS = 24L * 60 * 60 * 1000
        /** How much longer than its song a cover may take. */
        const val COVER_GRACE_MS = 3_000L
        const val YOUTUBE_FLAC_TIMEOUT_MS = 15L * 60L * 1000L
        val NON_AUDIO_EXTENSIONS = setOf("json", "part", "ytdl", "log", "flac", "jpg", "webp", "png")
    }

}
