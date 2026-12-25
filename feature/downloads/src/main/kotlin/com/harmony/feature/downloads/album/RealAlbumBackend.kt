package com.harmony.feature.downloads.album

import android.content.Context
import com.harmony.core.model.RepeatMode
import com.harmony.core.model.ShuffleMode
import com.harmony.core.model.Song
import com.harmony.core.ui.network.InternetMonitor
import com.harmony.domain.library.repository.AlbumJourney
import com.harmony.domain.library.repository.AlbumJourneyRepository
import com.harmony.domain.library.repository.FavoritesRepository
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.library.usecase.ScanLibraryUseCase
import com.harmony.domain.playback.PlaybackController
import com.harmony.feature.downloads.AlbumBatch
import com.harmony.feature.downloads.AlbumDownloadQueue
import com.harmony.feature.downloads.AlbumEdition
import com.harmony.feature.downloads.AlbumMetadataClient
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.QualityCeiling
import com.harmony.feature.downloads.SoulseekClient
import com.harmony.feature.downloads.SoulseekConnectionStatus
import com.harmony.feature.downloads.SpotiFlacDownloadEngine
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacRequestOwner
import com.harmony.feature.downloads.WifiOnly
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Singleton

/** The album page on the app's one album queue ([AlbumDownloadQueue]), Deezer's metadata and the library. */
@Singleton
class RealAlbumBackend @Inject constructor(
    @ApplicationContext context: Context,
    private val metadata: AlbumMetadataClient,
    private val albums: AlbumJourneyRepository,
    private val songs: LibraryRepository,
    private val playback: PlaybackController,
    private val favorites: FavoritesRepository,
    private val scan: ScanLibraryUseCase,
    private val spoti: SpotiFlacDownloadEngine,
    private val albumQueue: AlbumDownloadQueue,
    soulseekClient: SoulseekClient,
    quality: QualityCeiling,
    wifi: WifiOnly,
) : AlbumBackend {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val internet = InternetMonitor.get(context).state

    override val online: StateFlow<Boolean> = internet.map { it.ready }.stateIn(scope, SharingStarted.Eagerly, internet.value.ready)
    override val journeys: StateFlow<List<AlbumJourney>> = albums.journeys
    override val batches: StateFlow<List<AlbumBatch>> = albumQueue.batches
    override val library: Flow<List<Song>> = songs.observeSongs()
    override val favourites: Flow<Set<String>> = favorites.observeFavorites().map { list -> list.map { it.uri }.toSet() }
    override val soulseek: Flow<SoulseekConnectionStatus> = soulseekClient.connectionState.map { it.status }
    override val ceiling: StateFlow<SpotiFlacOutputFormat> = quality.ceiling
    override val wifiOnly: StateFlow<Boolean> = wifi.on
    override val checksPassed: Flow<Unit> = spoti.verificationEvents
        .filter { it.accepted }
        .map { spoti.clearPendingVerificationTrackFor(SpotiFlacRequestOwner.ALBUM_DOWNLOAD) }

    override suspend fun search(title: String, artist: String, aliases: Set<String>) = metadata.search(title, artist, aliases)
    override suspend fun edition(deezerId: String): AlbumEdition? = metadata.edition(deezerId)
    override suspend fun load(albumId: String, edition: AlbumEdition): AlbumJourney = metadata.load(albumId, edition)
    override suspend fun save(album: AlbumJourney) = albums.save(album)
    override suspend fun queue(albumId: String, source: DownloadSource, format: SpotiFlacOutputFormat, wifiOnly: Boolean): Int =
        albumQueue.queue(albumId, source, format, wifiOnly)

    override suspend fun pause(albumId: String) { albumQueue.pause(albumId) }
    override suspend fun resume(albumId: String) = albumQueue.resume(albumId)
    override suspend fun cancel(albumId: String) = albumQueue.cancel(albumId)
    override suspend fun retryTrack(albumId: String, trackId: String) = albumQueue.retryTrack(albumId, trackId)
    override suspend fun skipTrack(albumId: String, trackId: String) { albumQueue.skipTrack(albumId, trackId) }
    override suspend fun select(albumId: String, trackId: String?, selected: Boolean) = albumQueue.select(albumId, trackId, selected)

    override suspend fun play(album: AlbumJourney, shuffle: Boolean): Boolean {
        scan(force = false).collect { }
        val local = songs.observeSongs().first().associateBy { it.uri }
        val here = album.tracks.mapNotNull { local[it.uri] }
        if (here.isEmpty()) return false
        playback.setRepeatMode(RepeatMode.OFF)
        if (shuffle) {
            playback.setQueue(here.shuffled())
        } else {
            playback.setShuffleMode(ShuffleMode.OFF)
            playback.setQueue(here)
        }
        return true
    }

    override suspend fun toggleFavourite(uri: String) {
        val song = checkNotNull(songs.observeSongs().first().firstOrNull { it.uri == uri })
        favorites.toggle(song.id)
    }

    override suspend fun check(album: AlbumJourney): String? {
        val track = album.selectedMissing.firstOrNull()
        if (track != null) {
            spoti.rememberPendingVerificationTrackFor(
                IdentifiedTrack(
                    track.artist, track.title, "${track.artist} - ${track.title}",
                    album.coverUrl, album.title, track.durationMs, metadataId = track.id,
                ),
                SpotiFlacRequestOwner.ALBUM_DOWNLOAD,
            )
        } else {
            spoti.claimVerificationOwner(SpotiFlacRequestOwner.ALBUM_DOWNLOAD)
        }
        val results = spoti.verifyAllProviders(forceRefresh = true)
        if (results.any { it.usable }) return null
        return results.filter { it.pending && !it.authenticated }.firstNotNullOfOrNull { it.verificationUrl }
    }
}
