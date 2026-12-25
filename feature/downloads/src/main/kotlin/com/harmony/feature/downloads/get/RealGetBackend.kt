package com.harmony.feature.downloads.get

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.harmony.core.model.Song
import com.harmony.domain.library.repository.AlbumJourneyRepository
import com.harmony.feature.downloads.AlbumTrackStatus
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.feature.downloads.AlbumDownloadPolicy
import com.harmony.feature.downloads.AlbumDownloadQueue
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.AlbumMetadataClient
import com.harmony.feature.downloads.AlbumTrackMatcher
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.MusicDownloadRepository
import com.harmony.feature.downloads.QualityCeiling
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacSearchCandidate
import com.harmony.feature.downloads.downloadsAlbumId
import com.harmony.feature.downloads.queue.DownloadJob
import com.harmony.feature.downloads.queue.DownloadJobRepository
import com.harmony.feature.downloads.queue.DownloadRequest
import com.harmony.feature.downloads.queue.SongDownloader
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

/** Add's searches and the queue, as the app has them. */
class RealGetBackend @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: MusicDownloadRepository,
    private val metadata: AlbumMetadataClient,
    private val libraryRepository: LibraryRepository,
    private val queue: DownloadJobRepository,
    private val quality: QualityCeiling,
    private val wifi: com.harmony.feature.downloads.WifiOnly,
    private val albums: AlbumJourneyRepository,
    private val albumQueue: AlbumDownloadQueue,
) : GetBackend {
    override suspend fun searchSongs(query: String): List<SpotiFlacSearchCandidate> = repository.searchSpotiFlacTracks(query)
    override suspend fun searchAlbums(query: String): List<AlbumEdition> = metadata.searchAlbums(query.take(200))
    override suspend fun albumEdition(deezerId: String): AlbumEdition? = metadata.edition(deezerId)
    override suspend fun songName(deezerTrackId: String): String? = metadata.songName(deezerTrackId)

    override val library: Flow<List<Song>> = libraryRepository.observeSongs()
    override val jobs: Flow<List<DownloadJob>> = queue.jobs
    override val live: StateFlow<Map<Long, SongDownloader.Step>> = queue.live
    override val ceiling: StateFlow<SpotiFlacOutputFormat> = quality.ceiling
    override val wifiOnly: StateFlow<Boolean> = wifi.on

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val onlineState = MutableStateFlow(connected())
    override val online: StateFlow<Boolean> = onlineState.asStateFlow()

    init {
        runCatching {
            connectivity?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { onlineState.value = true }
                override fun onLost(network: Network) { onlineState.value = connected() }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    onlineState.value = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }
            })
        }
    }

    private fun connected(): Boolean {
        val manager = connectivity ?: return true
        val caps = manager.getNetworkCapabilities(manager.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override suspend fun enqueue(request: DownloadRequest): Long = queue.enqueue(request)

    override suspend fun queueAlbum(edition: AlbumEdition, source: DownloadSource, format: SpotiFlacOutputFormat, wifiOnly: Boolean): Int {
        val id = saved(edition, source, format)
        val album = albums.journeys.value.first { it.id == id }
        if (album.queuedAt > 0L || album.tracks.all { it.uri != null }) return 0
        // Get means the whole album (the songs the library lacks), whatever was ticked before.
        albumQueue.select(id, null, true)
        return albumQueue.queue(id, source, format, wifiOnly)
    }

    /** The edition's album id, its full tracklist saved first if it wasn't (as Album search did). */
    private suspend fun saved(edition: AlbumEdition, source: DownloadSource, format: SpotiFlacOutputFormat): String {
        albums.journeys.value.firstOrNull { it.editionId == edition.id }?.let { return it.id }
        val loaded = metadata.load(downloadsAlbumId(edition.id), edition)
        val songs = libraryRepository.observeSongs().first()
        albums.journeys.value.firstOrNull { it.editionId == edition.id }?.let { return it.id }
        albums.save(loaded.copy(source = source.name,
            format = AlbumDownloadPolicy.formatFor(source, format).name,
            tracks = loaded.tracks.map { track ->
                AlbumTrackMatcher.match(track, loaded.title, songs)?.let { song ->
                    track.copy(uri = song.uri, status = AlbumTrackStatus.IN_LIBRARY)
                } ?: track
            }))
        return loaded.id
    }
}
