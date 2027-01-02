package com.harmony.feature.downloads

import com.harmony.domain.online.CatalogTrack
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** What [YouTubeMix] asks of YouTube. */
internal interface YouTubeWeb {
    /** Where the video's own AAC is. */
    class Link(val videoId: String, val url: String, val durationMs: Long, val audioStart: Long)

    /** One piece of the audio; [total] is the whole file's size. */
    class Piece(val status: Int, val total: Long, val bytes: ByteArray)

    fun link(videoId: String): Link
    fun search(track: CatalogTrack): List<YouTubeVideo>
    fun read(url: String, from: Long, to: Long): Piece
}

/** YouTube through NewPipe Extractor: no Python to start, no sign-in. Blocking, for background threads. */
internal object NewPipeWeb : YouTubeWeb {
    private const val AAC_128 = 140
    private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    private val youTube by lazy {
        NewPipe.init(Web)
        ServiceList.YouTube
    }

    override fun link(videoId: String): YouTubeWeb.Link {
        val page = youTube.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
        page.fetchPage()
        val audio = page.audioStreams.firstOrNull { it.itag == AAC_128 && it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            ?: throw ContentNotAvailableException("requested format is not available")
        return YouTubeWeb.Link(videoId, audio.content, page.length * 1_000, audio.indexEnd + 1L)
    }

    override fun search(track: CatalogTrack): List<YouTubeVideo> {
        val search = youTube.getSearchExtractor("${track.artists.firstOrNull().orEmpty()} ${track.title}")
        search.fetchPage()
        return search.initialPage.items.filterIsInstance<StreamInfoItem>().take(5).map {
            YouTubeVideo(youTube.streamLHFactory.getId(it.url), it.name, it.uploaderName.orEmpty(), it.duration * 1_000)
        }
    }

    override fun read(url: String, from: Long, to: Long): YouTubeWeb.Piece {
        val connection = open(url)
        connection.setRequestProperty("Range", "bytes=$from-$to")
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_PARTIAL) {
            connection.disconnect()
            return YouTubeWeb.Piece(status, 0, ByteArray(0))
        }
        val range = connection.getHeaderField("Content-Range").orEmpty()
        val total = range.substringAfterLast('/').toLongOrNull()
        if (total == null || !range.startsWith("bytes $from-")) throw IOException("YouTube sent another part of the song")
        // Read to the end and not disconnected: the next piece comes over the same connection.
        val bytes = connection.inputStream.use { it.readBytes() }
        if (bytes.isEmpty() || bytes.size > to - from + 1) throw IOException("YouTube sent a broken part of the song")
        return YouTubeWeb.Piece(status, total, bytes)
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 15_000
        setRequestProperty("User-Agent", USER_AGENT)
    }

    private object Web : Downloader() {
        override fun execute(request: Request): Response {
            val connection = open(request.url())
            connection.requestMethod = request.httpMethod()
            request.headers().forEach { (name, values) ->
                values.forEachIndexed { i, value ->
                    if (i == 0) connection.setRequestProperty(name, value) else connection.addRequestProperty(name, value)
                }
            }
            request.dataToSend()?.let { data ->
                connection.doOutput = true
                connection.outputStream.use { it.write(data) }
            }
            val status = connection.responseCode
            if (status == 429) {
                connection.disconnect()
                throw ReCaptchaException("YouTube asks for a captcha", request.url())
            }
            val body = (if (status >= 400) connection.errorStream else connection.inputStream)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            // The status line comes under a null name.
            val headers = connection.headerFields.filterKeys { name: String? -> name != null }
            return Response(status, connection.responseMessage.orEmpty(), headers, body, connection.url.toString())
        }
    }
}
