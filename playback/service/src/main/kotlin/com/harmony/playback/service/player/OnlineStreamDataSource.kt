package com.harmony.playback.service.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.OnlineStreams
import com.harmony.domain.playback.StreamReader
import java.io.File
import java.io.IOException

/** Reads an online song that is still downloading from its download, and everything else through [files]. */
internal class OnlineStreamDataSource(private val files: DataSource) : DataSource {
    private var uri: Uri? = null
    /** Chosen at the first open and kept: the player seeks by what it read then. */
    private var reader: StreamReader? = null
    private var left = C.LENGTH_UNSET.toLong()

    override fun addTransferListener(transferListener: TransferListener) = files.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        if (dataSpec.uri != uri) {
            uri = dataSpec.uri
            reader = streamFor(dataSpec.uri)?.let(::StreamReader)
        }
        val stream = reader ?: return files.open(dataSpec)
        val rest = stream.length?.minus(dataSpec.position)
        if (rest != null && rest < 0) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        stream.open(dataSpec.position)
        left = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else rest ?: C.LENGTH_UNSET.toLong()
        return left
    }

    private fun streamFor(uri: Uri): OnlineStreams.Stream? {
        val path = uri.path ?: return null
        if (OnlineSongs.keyOf(uri.toString()) == null) return null
        // Asked for first: the finished file is in its place before the download is let go of.
        val stream = OnlineStreams.get(path)
        return stream.takeUnless { File(path).isFile }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val stream = reader ?: return files.read(buffer, offset, length)
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val read = try {
            stream.read(buffer, offset, if (left > 0) minOf(left, length.toLong()).toInt() else length)
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        if (read < 0) return C.RESULT_END_OF_INPUT
        if (left > 0) left -= read
        return read
    }

    override fun getUri(): Uri? = if (reader == null) files.uri else uri

    override fun getResponseHeaders(): Map<String, List<String>> = if (reader == null) files.responseHeaders else emptyMap()

    override fun close() {
        reader?.close() ?: files.close()
    }

    class Factory(private val files: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = OnlineStreamDataSource(files.createDataSource())
    }
}
