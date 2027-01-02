package com.harmony.app

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import com.harmony.core.common.crash.DiagnosticsLog
import com.harmony.domain.library.discovery.TrackIdentity
import com.harmony.domain.library.repository.LibraryRepository
import com.harmony.domain.online.OnlineForYou
import com.harmony.domain.online.OnlineCatalog
import com.harmony.domain.online.CandidatePreparer
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.LocalCopies
import com.harmony.domain.online.OnlineMixCoordinator
import com.harmony.domain.online.OnlineMixFeed
import com.harmony.domain.online.NameSearch
import com.harmony.domain.online.SeedCleaner
import com.harmony.domain.online.SongGuesser
import com.harmony.data.shuffle.TasteMemory
import com.harmony.domain.online.UrlConnectionTransport
import com.harmony.domain.online.YtMusicClient
import com.harmony.feature.downloads.FileFingerprinter
import com.harmony.feature.downloads.OnlineMixPreparer
import com.harmony.feature.downloads.OnlineSongKeeperImpl
import com.harmony.domain.playback.OnlineSongKeeper
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The online side of "Mix din piesa asta": YouTube Music for discovery (no
 * account), the paired Python server or optional Mornye for audio, and
 * the phone library for recordings it already has.
 * Used only while the setting is on (SettingsApplier sets the mix source;
 * OFFLINE makes no request at all).
 */
@Module
@InstallIn(SingletonComponent::class)
object OnlineMixModule {
    /** "Keep" for online mix songs: their prepared file, copied into the library. */
    @Provides
    @Singleton
    fun onlineSongKeeper(keeper: OnlineSongKeeperImpl): OnlineSongKeeper = keeper

    /** YouTube Music, for the mixes and for Listen's recommendations. */
    @Provides
    @Singleton
    fun onlineCatalog(): OnlineCatalog = YtMusicClient(
        UrlConnectionTransport(),
        location = Locale.getDefault().country.takeIf { it.length == 2 },
        onError = { what, error -> DiagnosticsLog.error("ONLINE_MIX", what, error) },
    )

    @Provides
    @Singleton
    fun onlineForYou(catalog: OnlineCatalog): OnlineForYou = OnlineForYou(catalog)

    @Provides
    fun candidatePreparer(preparer: OnlineMixPreparer): CandidatePreparer = preparer

    @Provides
    fun localCopies(library: LibraryLocalCopies): LocalCopies = library

    @Provides
    @Singleton
    fun onlineMixFeed(
        catalog: OnlineCatalog,
        preparer: OnlineMixPreparer,
        local: LibraryLocalCopies,
        fingerprinter: FileFingerprinter,
        taste: TasteMemory,
        guesser: GeminiNanoGuesser,
        engine: com.harmony.feature.downloads.SpotiFlacDownloadEngine,
    ): OnlineMixFeed {
        val transport = UrlConnectionTransport()
        val scope = CoroutineScope(
            SupervisorJob() + Dispatchers.Default +
                CoroutineExceptionHandler { _, error ->
                    Log.e("ONLINE_MIX", "online mix stopped", error)
                    DiagnosticsLog.error("ONLINE_MIX", "online mix stopped", error)
                },
        )
        return OnlineMixCoordinator(
            catalog = catalog,
            preparer = preparer,
            local = local,
            // Tags not enough: the file is recognised by its sound (only a fingerprint is sent).
            fingerprinter = fingerprinter,
            // Nothing else found it: the name searched as free text on Deezer, then on YouTube Music
            // (free, no account), then Gemini Nano on the phones that have it.
            guesser = SongGuesser.firstOf(NameSearch.deezer(transport), NameSearch.catalog(catalog), guesser),
            // What each radio puts together, remembered for the offline mix (names and ids only).
            radioObserver = { seedSongId, seed, sameSong, tracks ->
                taste.record(
                    seedSongId = seedSongId,
                    seedArtist = SeedCleaner.artistOf(seed).orEmpty(),
                    sameSong = sameSong,
                    tracks = tracks.map { TasteMemory.Track(it.title, it.artists.firstOrNull().orEmpty()) },
                )
            },
            // Nothing that goes wrong online may take the app down: it is logged, and the
            // coordinator reports it as the mix's state (the library's mix plays on).
            scope = scope,
            // Ids, counts and timings only.
            log = { line ->
                Log.i("ONLINE_MIX", line)
                DiagnosticsLog.line("ONLINE_MIX", line.removePrefix("ONLINE_MIX "))
            },
            onError = { what, error -> DiagnosticsLog.error("ONLINE_MIX", what, error) },
            // The coordinator can hold two ready copies. The MP3 scheduler limits network
            // prefetch to the next song and pauses reads when playback needs the connection.
            lookahead = 2,
            maxExpansions = 2,
            busyGraceMs = 2_500L,
        ).also { coordinator ->
            // A check finished in Downloads: the mix that waited for it carries on now.
            scope.launch { engine.verificationEvents.collect { if (it.accepted) coordinator.retryAfterSignIn() } }
            // A successful preflight or a delivery can also clear the pending
            // challenge without a browser return. Ignore the initial snapshot.
            scope.launch {
                engine.setAsideVerification.drop(1).collect { if (it == null) coordinator.retryAfterSignIn() }
            }
        }
    }
}

/**
 * The library's song for a recording, when it has one that plays: same lead
 * artist, base title and versions, and a length within a few seconds when
 * both are known (TrackIdentity, as Discover matches). Keeps a lightweight
 * identity index only while in use, invalidated on library mutations and
 * evicted once idle.
 */
@Singleton
class LibraryLocalCopies @Inject constructor(
    private val library: LibraryRepository,
    @ApplicationContext private val context: Context,
) : LocalCopies {
    private data class Candidate(
        val id: Long,
        val uri: String,
        val identity: TrackIdentity,
    )

    private val lock = Mutex()
    private val watcherScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var generation = 0L
    private var builtAt: Long? = null
    private var lastUsedAt: Long = 0L
    private var index: Map<String, List<Candidate>>? = null
    private var invalidator: Job? = null
    private var evictor: Job? = null

    override suspend fun find(track: CatalogTrack): Long? {
        val probe = TrackIdentity.of(track.title, track.artists.firstOrNull().orEmpty(), track.durationMs ?: 0)
        val candidates = index()[probe.key] ?: return null
        for (candidate in candidates) {
            if (TrackIdentity.same(probe, candidate.identity) && opens(candidate.uri)) {
                return candidate.id
            }
        }
        return null
    }

    private suspend fun index(): Map<String, List<Candidate>> = lock.withLock {
        val now = SystemClock.elapsedRealtime()
        lastUsedAt = now
        val existing = index
        val previous = builtAt
        if (existing != null && previous != null && now - previous < REFRESH_MS) {
            scheduleIdleEvictionLocked(generation)
            return@withLock existing
        }
        val fresh = withContext(Dispatchers.IO) {
            library.observeSongs().first()
                .asSequence()
                .filter { it.id >= 0 }
                .map { song -> Candidate(song.id, song.uri, TrackIdentity.of(song.title, song.artist, song.durationMs)) }
                .groupBy { it.identity.key }
        }
        val gen = ++generation
        index = fresh
        builtAt = SystemClock.elapsedRealtime()
        lastUsedAt = builtAt!!
        startInvalidatorLocked(gen)
        scheduleIdleEvictionLocked(gen)
        fresh
    }

    private fun startInvalidatorLocked(gen: Long) {
        invalidator?.cancel()
        invalidator = watcherScope.launch {
            try {
                // Any write to the songs table (scan, download, keep, delete) triggers a new emission.
                library.observeSongCount().drop(1).first()
                clearIfGeneration(gen, onlyIfIdle = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Ignore transient observation errors; TTL/eviction still bounds staleness.
            }
        }
    }

    private fun scheduleIdleEvictionLocked(gen: Long) {
        evictor?.cancel()
        evictor = watcherScope.launch {
            delay(IDLE_EVICT_MS)
            clearIfGeneration(gen, onlyIfIdle = true)
        }
    }

    private suspend fun clearIfGeneration(gen: Long, onlyIfIdle: Boolean) = lock.withLock {
        if (generation != gen) return@withLock
        if (onlyIfIdle && SystemClock.elapsedRealtime() - lastUsedAt < IDLE_EVICT_MS) return@withLock
        index = null
        builtAt = null
        val inv = invalidator
        invalidator = null
        val ev = evictor
        evictor = null
        inv?.cancel()
        ev?.cancel()
    }

    private suspend fun opens(uri: String): Boolean = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private companion object {
        const val REFRESH_MS = 5 * 60_000L
        const val IDLE_EVICT_MS = 60_000L
    }
}
