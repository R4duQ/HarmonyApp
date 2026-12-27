package com.harmony.playback.service.player

import android.content.Context
import android.os.Build
import android.os.Handler
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import com.harmony.core.eq.AudioOutputMonitor
import com.harmony.core.eq.CustomEqAudioProcessor
import com.harmony.core.eq.EqDebug
import com.harmony.core.eq.HiResEqAudioSink
import com.harmony.core.eq.OutputDeviceType
import com.harmony.core.eq.OutputRoute
import com.harmony.core.media.artwork.ArtworkCache
import com.harmony.core.media.artwork.ArtworkProvider
import com.harmony.core.model.EqSettings
import com.harmony.core.model.ReplayGainMode
import com.harmony.core.model.Song
import com.harmony.domain.library.dolby.DolbyKeys
import com.harmony.domain.library.dolby.DolbyVersion
import com.harmony.domain.library.dolby.DolbyVersionRepository
import com.harmony.domain.playback.AudioLevels
import com.harmony.domain.playback.ClarityLive
import com.harmony.core.model.StudioWave
import com.harmony.domain.playback.ClarityTelemetrySource
import com.harmony.domain.playback.EqLive
import com.harmony.domain.playback.EqOutput
import com.harmony.domain.playback.DspTelemetrySource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * Owner of the two [ExoPlayer]s behind [player] and everything that must be
 * configured at construction time (audio sink, renderers, attributes).
 *
 * Responsibilities:
 *  - Gapless playback: ExoPlayer plays adjacent items in a playlist gaplessly
 *    by default for formats carrying gapless metadata (MP3 LAME/iTunes tags,
 *    AAC) and inherently sample-accurate formats (FLAC/WAV/ALAC). We keep a
 *    single playlist-based queue (never one-item-at-a-time) so this works.
 *  - Speed & pitch: [setSpeed]. With pitch correction ON we set pitch=1.0 and
 *    only vary speed. With correction OFF we set pitch=speed for a "tape
 *    speed" effect. (On the EQ's float path AudioTrack applies both.)
 *  - The equalizer: the native float engine from core:eq-engine
 *    ([CustomEqAudioProcessor]) running in a [HiResEqAudioSink], so 24-bit and
 *    hi-res files reach it whole. It also carries ReplayGain (as a level gain
 *    ahead of its limiter), Auto (live spectral auto-calibration, in the engine), the
 *    output-device protection ([AudioOutputMonitor]) and the analyser the
 *    screens poll through [AudioLevels].
 *  - Crossfade: two players taking turns, see [TwinPlayer]. Each has its own
 *    engine, so the song coming in sounds exactly as it will once it plays
 *    alone; only the one playing reports to the screen.
 *
 * This class deliberately does NOT know about MediaSession, notifications,
 * Android Auto, or Smart Shuffle. It is a pure audio engine.
 */
@OptIn(UnstableApi::class)
class HarmonyPlayer(
    private val context: Context,
    @Suppress("UNUSED_PARAMETER")
    private val artworkCache: ArtworkCache,
    /** A computer's songs in the queue (Universal Queue, stage 6): read from the phone's copy or the computer. */
    private val remoteMedia: com.harmony.playback.service.connect.RemoteMedia? = null,
    /** Songs' Dolby versions: a song plays from its own when there is one this phone can decode. */
    private val dolby: DolbyVersionRepository? = null,
) {

    /** One ExoPlayer and the equalizer engine in its sink. */
    private class Engine(
        val exo: ExoPlayer,
        val equalizer: CustomEqAudioProcessor,
    )

    private val engines: List<Engine>

    /** The player everything uses: the session, the queue, the settings. */
    val player: TwinPlayer

    private var pitchCorrection: Boolean = true
    private var replayGainMode: ReplayGainMode = ReplayGainMode.OFF
    private var eq = EqSettings()
    private var referenceJob: kotlinx.coroutines.Job? = null

    /** Song metadata for the current queue, keyed by mediaId, for RG lookup. */
    private val songsById = mutableMapOf<String, Song>()

    /** Error-recovery budgets. Touched only on the player's application thread. */
    private var retriesForCurrentItem = 0
    private var failedItemsInARow = 0

    /** 200 ms hops past corrupt frames in the current item, and stall nudges; reset per item. */
    private var hopsForCurrentItem = 0
    private var nudgesForCurrentItem = 0

    /** Follows the output (speaker, wired, Bluetooth, USB DAC) for the engines. */
    private val outputMonitor: AudioOutputMonitor

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * The songs (by their own file's URI) whose Dolby version the players were
     * given, and the ones whose Dolby version failed to play this session and
     * so play from their own file. Main thread only, like the players.
     */
    private val dolbyInUse = mutableMapOf<String, DolbyVersion>()
    /** Maps ownUri -> the specific Dolby URI that failed this session, so unrelated DB updates never retry it. */
    private val dolbyRefused = mutableMapOf<String, String>()

    init {
        engines = listOf(buildEngine(handleAudioFocus = true), buildEngine(handleAudioFocus = false))
        player = TwinPlayer(engines[0].exo, engines[1].exo)

        for (engine in engines) {
            // Each player sets its own song's level, the waiting one too when
            // it loads the next song, so it is ready before it is heard. Auto
            // needs no telling: it listens to whatever plays, continuously.
            engine.exo.addListener(object : Player.Listener {
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    engine.equalizer.setLevelGainDb(replayGainDbFor(engine.exo.currentMediaItem))
                    // Clarity learns each song's balance afresh (not the one this engine played before).
                    engine.equalizer.clarityNewTrack()
                }
            })
        }

        outputMonitor = AudioOutputMonitor(
            context,
            onBitPerfectChanged = ::onBitPerfectChanged,
            onRouteChanged = ::onRouteChanged,
        )
        outputMonitor.start()
        onRouteChanged(outputMonitor.route.value)
        startAnalyser()
        startEqStatus()
        startStallWatchdog()
        observeDolbyChanges()

        player.addListener(object : Player.Listener {
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                // A MediaController changes speed directly on the player.
                // Keep its pitch consistent without resetting that speed.
                applyPlaybackParameters()
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // A new item gets a fresh retry budget. Retrying the SAME
                // item calls prepare() without a transition, so the counter
                // only resets when we genuinely move on.
                retriesForCurrentItem = 0
                hopsForCurrentItem = 0
                nudgesForCurrentItem = 0
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                // Audio is flowing again, so whatever went wrong is behind
                // us and the queue-level budget can be handed back.
                if (playbackState == Player.STATE_READY) failedItemsInARow = 0
            }

            override fun onDeviceInfoChanged(deviceInfo: androidx.media3.common.DeviceInfo) = outputMonitor.refresh()

            override fun onPlayerError(error: PlaybackException) = recoverFrom(error)
        })
    }

    private fun buildEngine(handleAudioFocus: Boolean): Engine {
        val equalizer = CustomEqAudioProcessor().apply {
            setSpectrumBarCount(AudioLevels.SPECTRUM_BARS)
            setAnalyzerEnabled(false)
            setEqEnabled(false)
        }
        val exo = ExoPlayer.Builder(context, renderersFactory(equalizer))
            .setMediaSourceFactory(dolbyAware(DefaultMediaSourceFactory(dataSources(), resilientExtractors())))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                handleAudioFocus,
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones unplugged
            // "Previous" goes back a song for the first 5 s of one, then restarts it: the
            // mini player's left button shows the same (previous track, then replay).
            .setMaxSeekToPreviousPositionMs(MAX_SEEK_TO_PREVIOUS_MS)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        return Engine(exo, equalizer)
    }

    private val activeEngine: Engine get() = engines.firstOrNull { it.exo === player.active } ?: engines[0]

    /**
     * Puts the player back to work after an error instead of leaving it dead.
     *
     * Without this the player parked in STATE_IDLE the moment anything went
     * wrong — a bad frame in a FLAC, a decoder giving up, a file replaced
     * underneath us by a download, an audio-sink write failing across a
     * Bluetooth route change. Nothing ever called prepare() again, so the
     * song simply stopped. Media3 then dropped the media notification, the
     * service left the foreground, and Android reclaimed the process: from
     * the outside, the app "closed" on its own.
     *
     * Recovery is deliberately budgeted in two directions. One retry of the
     * same item handles the transient case (route changes, a momentary sink
     * failure) where re-preparing at the same position is exactly right.
     * Past that the item is treated as genuinely broken and skipped. And if
     * items keep failing one after another we stop rather than sprint
     * through the whole queue burning CPU on a problem that clearly isn't
     * per-file — a queue of unreadable files should go quiet, not spin.
     */
    private fun recoverFrom(error: PlaybackException) {
        val index = player.currentMediaItemIndex
        val position = player.currentPosition.coerceAtLeast(0)
        Log.e(
            TAG,
            "Playback error on item $index (${error.errorCodeName}); " +
                "retries=$retriesForCurrentItem failedInARow=$failedItemsInARow",
            error,
        )
        EqDebug.decoderError(error.errorCodeName, position, error.cause?.message)

        // A Dolby version that will not play: the same song from its own file, at the same spot.
        val failedItem = player.currentMediaItem
        val ownUri = failedItem?.localConfiguration?.uri?.toString()
        val failedDolby = ownUri?.let { dolbyInUse.remove(it) }
        if (ownUri != null && failedDolby != null) {
            dolbyRefused[ownUri] = failedDolby.uri
            if (isMissingDolbyFile(error)) {
                dolby?.let { repo ->
                    scope.launch(Dispatchers.IO) {
                        try {
                            repo.forget(failedDolby.uri)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
            Log.w(TAG, "The Dolby version of item $index did not play; playing its own file.")
            // A different cache key makes the players build the source again (see dolbyAware).
            player.replaceMediaItem(index, failedItem.buildUpon().setCustomCacheKey(OWN_FILE_KEY).build())
            player.seekTo(index, position)
            player.prepare()
            return
        }

        // A corrupt frame in an offline file: hop 200 ms past it and play on,
        // rather than retry the same spot (which fails again) and lose the
        // whole song. A few hops per song at most; then the old budget applies.
        val duration = player.duration
        if (error.errorCode in CORRUPT_STRETCH_ERRORS && hopsForCurrentItem < MAX_HOPS_PER_ITEM &&
            (duration == C.TIME_UNSET || position + CORRUPT_HOP_MS < duration)
        ) {
            hopsForCurrentItem++
            EqDebug.decoderSkip(position, position + CORRUPT_HOP_MS)
            player.seekTo(index, position + CORRUPT_HOP_MS)
            player.prepare()
            return
        }

        if (failedItemsInARow >= MAX_FAILED_ITEMS_IN_A_ROW) {
            Log.e(TAG, "Giving up: $failedItemsInARow items failed in a row.")
            return
        }

        if (retriesForCurrentItem < MAX_RETRIES_PER_ITEM) {
            retriesForCurrentItem++
            // Seeking is legal in STATE_IDLE; the position is applied when
            // prepare() re-acquires the source, so a transient failure
            // resumes where it stopped rather than at the top of the track.
            player.seekTo(index, position)
            player.prepare()
            return
        }

        retriesForCurrentItem = 0
        failedItemsInARow++
        if (player.hasNextMediaItem()) {
            Log.w(TAG, "Item $index unplayable after $MAX_RETRIES_PER_ITEM retries; skipping.")
            player.seekToNextMediaItem()
            player.prepare()
        } else {
            Log.e(TAG, "Item $index unplayable and nothing follows it; stopping.")
        }
    }

    // -- Queue ---------------------------------------------------------------

    fun setQueue(songs: List<Song>, startIndex: Int, playWhenReady: Boolean) {
        songsById.clear()
        songs.forEach { songsById[it.id.toString()] = it }
        player.setMediaItems(songs.map { it.toMediaItem() }, startIndex, C.TIME_UNSET)
        player.playWhenReady = playWhenReady
        player.prepare()
        applyReplayGainForCurrentItem()
    }

    fun addToQueue(song: Song) {
        songsById[song.id.toString()] = song
        player.addMediaItem(song.toMediaItem())
    }

    fun addNext(song: Song) {
        songsById[song.id.toString()] = song
        val insertAt = (player.currentMediaItemIndex + 1)
            .coerceAtMost(player.mediaItemCount)
        player.addMediaItem(insertAt, song.toMediaItem())
    }

    // -- Speed / pitch -------------------------------------------------------

    fun setSpeed(newSpeed: Float) {
        val speed = newSpeed.takeIf { it.isFinite() }?.coerceIn(0.25f, 3.0f) ?: 1f
        player.playbackParameters = PlaybackParameters(speed, if (pitchCorrection) 1f else speed)
    }

    fun setPitchCorrection(enabled: Boolean) {
        pitchCorrection = enabled
        applyPlaybackParameters()
    }

    private fun applyPlaybackParameters() {
        val speed = player.playbackParameters.speed
        val pitch = if (pitchCorrection) 1.0f else speed
        if (player.playbackParameters.pitch != pitch) {
            player.playbackParameters = PlaybackParameters(speed, pitch)
        }
    }

    // -- ReplayGain ----------------------------------------------------------

    fun setReplayGainMode(mode: ReplayGainMode) {
        replayGainMode = mode
        applyReplayGainForCurrentItem()
    }

    private fun applyReplayGainForCurrentItem() {
        for (engine in engines) engine.equalizer.setLevelGainDb(replayGainDbFor(engine.exo.currentMediaItem))
    }

    private fun replayGainDbFor(item: MediaItem?): Float {
        // The song's ReplayGain was measured on its own file; a Dolby mix is levelled differently.
        val ownUri = item?.localConfiguration?.uri?.toString()
        if (ownUri != null && (ownUri in dolbyInUse || dolby?.playableFor(ownUri)?.uri == ownUri)) return 0f
        val song = item?.mediaId?.let(songsById::get)
        val extras = item?.mediaMetadata?.extras
        val track = ReplayGainMetadata.gain(extras, ReplayGainMetadata.TRACK) ?: song?.replayGainTrackDb
        val album = ReplayGainMetadata.gain(extras, ReplayGainMetadata.ALBUM) ?: song?.replayGainAlbumDb
        val gainDb = when (replayGainMode) {
            ReplayGainMode.OFF -> null
            ReplayGainMode.TRACK -> track
            ReplayGainMode.ALBUM -> album ?: track
        }
        return gainDb ?: 0f
    }

    // -- Equalizer -------------------------------------------------------------

    fun setEqualizer(settings: EqSettings) {
        val before = eq
        eq = settings
        // Pro takes the place of the ten sliders; they rest flat under it.
        val pro = settings.pro.takeIf { settings.proActive }
        val proPreamp = pro?.effectivePreampDb ?: 0f
        val gains = EqSettings.sanitize(settings.bandGainsDb.takeIf { pro == null }).toFloatArray()
        for (engine in engines) {
            // The sliders; with Auto on, the engine adds its live offsets to them.
            engine.equalizer.setBandGains(gains)
            engine.equalizer.setPreampDb(if (pro == null) settings.preampDb else 0f)
            engine.equalizer.parametric.set(pro?.bands.orEmpty(), proPreamp)
            engine.equalizer.setEqEnabled(settings.enabled)
            engine.equalizer.setAutoMode(settings.autoActive)
            // Clarity Live runs while the EQ is on; the engine rests Auto while it does.
            val on = settings.enabled && settings.clarity
            engine.equalizer.setClarity(on && settings.studio.classic, settings.clarityIntensity, settings.clarityBalance)
            engine.equalizer.setStudio(settings.studio, on)
        }
        if (settings.studio.sideFile != before.studio.sideFile) loadReference(settings.studio.sideFile)
        if (settings.bitPerfectUsb != before.bitPerfectUsb) applyBitPerfect()
    }

    /** Only an explicit, persisted SAF selection can feed this local analysis bus. */
    private fun loadReference(path: String) {
        referenceJob?.cancel()
        for (engine in engines) engine.equalizer.setReference(null)
        ClarityLive.referenceStatus = if (path.isEmpty()) "" else "Loading WAV…"
        if (path.isEmpty()) return
        referenceJob = scope.launch {
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val uri = android.net.Uri.parse(path)
                    val resolver = context.contentResolver
                    require(uri.scheme == "content" && resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission })
                    resolver.openInputStream(uri)!!.use { StudioWave.read(it, minOf(StudioWave.LIMIT, (Runtime.getRuntime().maxMemory() / 4).toInt())) }
                }
            }
            if (eq.studio.sideFile != path) return@launch
            val wave = result.getOrNull()
            for (engine in engines) engine.equalizer.setReference(wave)
            ClarityLive.referenceStatus = if (wave != null) "WAV · ${wave.rate} Hz · ${"%.1f".format(java.util.Locale.US, wave.durationMs / 1000.0)} s"
                else "Reference unavailable · using Main. Select a readable, shorter PCM WAV."
        }
    }

    /** Keeps the screen's hardware badge on the rate the playing engine runs at. */
    private fun startEqStatus() {
        scope.launch {
            while (true) {
                val rate = activeEngine.equalizer.sampleRate
                if (rate != EqLive.status.value.sampleRate) EqLive.update { it.copy(sampleRate = rate) }
                delay(STATUS_EVERY_MS)
            }
        }
    }

    // -- Output routing and bit-perfect USB -------------------------------------

    private fun onRouteChanged(route: OutputRoute) {
        for (engine in engines) engine.equalizer.setOutputDeviceType(route.type)
        EqLive.update {
            it.copy(
                output = when (route.type) {
                    OutputDeviceType.PHONE_SPEAKER -> EqOutput.PHONE_SPEAKER
                    OutputDeviceType.WIRED_HEADPHONES -> EqOutput.WIRED_HEADPHONES
                    OutputDeviceType.BLUETOOTH_A2DP -> EqOutput.BLUETOOTH
                    OutputDeviceType.USB_DAC_HIRES -> EqOutput.USB_DAC
                },
                outputName = route.name,
                bitPerfectAvailable = route.type == OutputDeviceType.USB_DAC_HIRES &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            )
        }
        applyBitPerfect()
    }

    /** Asks for bit-perfect USB when the listener wants it and a DAC is there; lets it go otherwise. */
    private fun applyBitPerfect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val want = eq.bitPerfectUsb && outputMonitor.route.value.type == OutputDeviceType.USB_DAC_HIRES
        if (want == outputMonitor.bitPerfectActive.value) return
        val result = runCatching { outputMonitor.setBitPerfectUsbMode(want) }
        Log.i(TAG, "Bit-perfect USB ${if (want) "on" else "off"}: ${result.getOrElse { it.toString() }}")
    }

    /** Bit-perfect switched: every engine steps aside (or back in), from a fresh AudioTrack. */
    private fun onBitPerfectChanged(active: Boolean) {
        for (engine in engines) engine.equalizer.bitPerfectPassthrough = active
        EqLive.update { it.copy(bitPerfect = active) }
        // The sink picks the path when it is configured: rebuild it where the song is.
        if (player.playbackState != Player.STATE_IDLE && player.mediaItemCount > 0) {
            player.stop()
            player.prepare()
        }
    }

    // -- Analyser ----------------------------------------------------------------

    /**
     * Hands the screens the playing engine's telemetry. They poll it once per
     * frame on the main thread (AudioLevels.pollTelemetry: effective gains,
     * FFT and live preamp in one native call); the engines only feed the
     * analyser while a screen is watching.
     */
    private fun startAnalyser() {
        AudioLevels.source = DspTelemetrySource { gains, bars, peaks ->
            activeEngine.equalizer.pollDspTelemetry(gains, bars, peaks)
        }
        ClarityLive.source = ClarityTelemetrySource { response, levels, masks ->
            activeEngine.equalizer.clarityTelemetry(response, levels, masks)
        }
        ClarityLive.studio = { out -> activeEngine.equalizer.studioTelemetry(out) }
        ClarityLive.referenceEnded = { activeEngine.equalizer.referenceEnded }
        scope.launch {
            AudioLevels.watchers.collect { count ->
                for (engine in engines) engine.equalizer.setAnalyzerEnabled(count > 0)
            }
        }
    }

    /**
     * Extractors that cope with real-world offline files: constant-bitrate
     * seeking for MP3/AAC/AMR files without a seek table (always, even where
     * the length is unknown), and index seeking for MP3s whose VBR headers are
     * missing or wrong, so a seek lands where it should instead of somewhere
     * the extractor then can't sync from. The MP3 and FLAC extractors already
     * resync past corrupt frames on their own.
     */
    /** Files and content:// as before; a computer's songs through [RemoteMediaDataSource], online songs still downloading through [OnlineStreamDataSource]. */
    private fun dataSources(): androidx.media3.datasource.DataSource.Factory {
        val http = androidx.media3.datasource.DefaultHttpDataSource.Factory()
        val base: androidx.media3.datasource.DataSource.Factory =
            remoteMedia?.let { RemoteMediaDataSource.Factory(it, http) } ?: http
        return OnlineStreamDataSource.Factory(androidx.media3.datasource.DefaultDataSource.Factory(context, base))
    }

    /**
     * Gives the players a song's Dolby version in place of its own file, when
     * [DolbyVersionRepository.playableFor] has one. Only what is decoded
     * changes: the queue keeps the song's own item and URI, so the session,
     * Connect and the history see the same song as before.
     */
    private fun dolbyAware(base: MediaSource.Factory): MediaSource.Factory = object : MediaSource.Factory by base {
        override fun createMediaSource(mediaItem: MediaItem): MediaSource =
            base.createMediaSource(dolbyItemFor(mediaItem) ?: mediaItem)
    }

    private fun observeDolbyChanges() {
        val repository = dolby ?: return
        scope.launch {
            repository.playable.drop(1).collect { playableMap ->
                // Switching Dolby playback off clears the session refusal list so re-enabling can retry.
                if (playableMap.isEmpty()) dolbyRefused.clear()
                val count = player.mediaItemCount
                if (count <= 0) {
                    dolbyInUse.clear()
                    return@collect
                }
                val currentIndex = player.currentMediaItemIndex
                val position = if (currentIndex in 0 until count) player.currentPosition.coerceAtLeast(0L) else 0L
                val wasPlaying = player.playWhenReady

                // Snapshot current usage before replacing items so duplicate URIs in the queue are all updated.
                val previousInUse = dolbyInUse.toMap()
                val queuedUris = HashSet<String>(count)
                for (i in 0 until count) {
                    player.getMediaItemAt(i).localConfiguration?.uri?.toString()?.let(queuedUris::add)
                }
                dolbyInUse.keys.retainAll(queuedUris)

                var currentReplaced = false
                for (i in 0 until count) {
                    val item = player.getMediaItemAt(i)
                    val ownUri = item.localConfiguration?.uri?.toString() ?: continue
                    val wanted = playableMap[DolbyKeys.song(ownUri)]?.takeIf { it.uri != ownUri }
                    // Never interrupt playback to retry the exact Dolby file that already failed this session.
                    if (wanted != null && dolbyRefused[ownUri] == wanted.uri) continue
                    val active = previousInUse[ownUri]
                    if (wanted?.uri == active?.uri) continue

                    if (wanted != null) {
                        dolbyRefused.remove(ownUri)
                    } else {
                        dolbyInUse.remove(ownUri)
                    }
                    val cacheKey = if (wanted != null) "harmony:dolby:${wanted.uri}" else OWN_FILE_KEY
                    player.replaceMediaItem(i, item.buildUpon().setCustomCacheKey(cacheKey).build())
                    if (i == currentIndex) currentReplaced = true
                }

                if (currentReplaced) {
                    player.seekTo(currentIndex, position)
                    player.playWhenReady = wasPlaying
                    player.prepare()
                }
                applyReplayGainForCurrentItem()
            }
        }
    }

    private fun isMissingDolbyFile(error: PlaybackException): Boolean {
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) return true
        var cause: Throwable? = error.cause
        while (cause != null) {
            if (cause is java.io.FileNotFoundException || cause is SecurityException) return true
            cause = cause.cause
        }
        return false
    }

    private fun dolbyItemFor(item: MediaItem): MediaItem? {
        val repository = dolby ?: return null
        val local = item.localConfiguration ?: return null
        val ownUri = local.uri.toString()
        if (local.customCacheKey == OWN_FILE_KEY) {
            dolbyInUse.remove(ownUri)
            return null
        }
        val version = repository.playableFor(ownUri) ?: return null.also { dolbyInUse.remove(ownUri) }
        if (dolbyRefused[ownUri] == version.uri) {
            dolbyInUse.remove(ownUri)
            return null
        }
        // Standalone Dolby Atmos song: ownUri is already the Dolby file, with no separate FLAC fallback.
        if (version.uri == ownUri) {
            dolbyInUse.remove(ownUri)
            return null
        }
        // Do not block the main thread with ContentResolver I/O here; if the companion file
        // was deleted, ExoPlayer reports FileNotFound on its loader thread and recoverFrom()
        // switches cleanly to ownUri and forgets the missing version asynchronously.
        dolbyInUse[ownUri] = version
        return item.buildUpon().setUri(version.uri).setMimeType(null).build()
    }

    private fun resilientExtractors(): DefaultExtractorsFactory = DefaultExtractorsFactory()
        .setConstantBitrateSeekingEnabled(true)
        .setConstantBitrateSeekingAlwaysEnabled(true)
        .setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)

    /**
     * Playback that stands still with no error at all is what a stuck
     * decoder, extractor or audio path looks like: a position that doesn't
     * move while the player is supposed to play, until the listener seeks.
     * Once a second this checks for exactly that and, after a few seconds,
     * does what the listener would: seeks 200 ms on, which flushes the whole
     * chain. Never while playback is suppressed (a call, lost focus), paused,
     * or ended, and only a few times per song.
     */
    private fun startStallWatchdog() {
        scope.launch {
            var lastPosition = -1L
            var lastIndex = -1
            var stillSinceMs = 0L
            while (true) {
                delay(WATCHDOG_EVERY_MS)
                val state = player.playbackState
                // Only nudge STATE_READY where decoded audio should be advancing; leave STATE_BUFFERING
                // to ExoPlayer and RemoteMediaDataSource's own timeouts (e.g. 30 s HTTP 503 transcode waits).
                val shouldPlay = player.playWhenReady &&
                    player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                    state == Player.STATE_READY &&
                    player.mediaItemCount > 0
                val index = player.currentMediaItemIndex
                val position = player.currentPosition
                if (!shouldPlay || index != lastIndex || position != lastPosition) {
                    lastIndex = index
                    lastPosition = position
                    stillSinceMs = 0L
                    continue
                }
                stillSinceMs += WATCHDOG_EVERY_MS
                if (stillSinceMs < STALL_AFTER_MS || nudgesForCurrentItem >= MAX_NUDGES_PER_ITEM) continue
                val duration = player.duration
                val target = position + CORRUPT_HOP_MS
                if (duration != C.TIME_UNSET && target >= duration) {
                    if (player.hasNextMediaItem()) player.seekToNextMediaItem()
                } else {
                    player.seekTo(index, target)
                }
                nudgesForCurrentItem++
                EqDebug.playbackStall("ready, not advancing", position, stillSinceMs, target)
                stillSinceMs = 0L
            }
        }
    }

    private fun renderersFactory(equalizer: CustomEqAudioProcessor): DefaultRenderersFactory =
        object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink =
                // The EQ engine runs ahead of a float-output DefaultAudioSink:
                // Media3's own sink skips custom processors with float output,
                // and truncates to 16 bits before them without it.
                HiResEqAudioSink.create(context, equalizer)

            /** The phone's own decoders, 16-bit FLAC asked for as it is; the app has no decoder extensions. */
            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>,
            ) {
                out += FlacSafeAudioRenderer(
                    context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback, eventHandler, eventListener, audioSink,
                )
            }
        }.apply {
            // A decoder that fails to start (or dies) hands over to the next one
            // that can play the format, instead of failing the song.
            setEnableDecoderFallback(true)
        }

    fun release() {
        scope.cancel()
        AudioLevels.source = null
        ClarityLive.source = null
        ClarityLive.studio = null
        ClarityLive.referenceStatus = ""
        ClarityLive.referenceEnded = null
        outputMonitor.stop()
        player.release()
        // The players are released, so their audio threads no longer touch the engines.
        for (engine in engines) engine.equalizer.release()
    }

    /**
     * These are the items the player actually holds, so this metadata is
     * what every controller sees — the in-app UI, the notification, and the
     * Android Auto host.
     *
     * Artwork therefore cannot use `artworkUri` directly: that's a file://
     * path into this app's private storage. Coil reads it fine in-process,
     * which is why the phone looks right, but every out-of-process
     * controller sees an unreadable path and renders a blank square.
     *
     * So artwork goes out two ways at once. A content:// URI from
     * ArtworkProvider, which any process can resolve; and the bytes
     * themselves, which travel inside the binder transaction and need no
     * permission at all. Controllers take whichever they prefer, and the
     * bytes make the common case work even where the URI is refused.
     *
     * Bytes are scaled and attached per item because a queue is set one
     * item at a time here, not marshalled as one giant list — so the
     * transaction limit that rules bytes out for browse lists doesn't
     * apply.
     */
    private fun Song.toMediaItem(): MediaItem = MediaItem.Builder()
        .setMediaId(id.toString())
        .setUri(uri)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setExtras(ReplayGainMetadata.from(this))
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setAlbumArtist(albumArtist)
                .setDurationMs(durationMs.takeIf { it > 0 })
                .setArtworkUri(outOfProcessArtworkUri(this))
                .setTrackNumber(trackNumber)
                .setDiscNumber(discNumber)
                .build(),
        )
        .build()

    private fun outOfProcessArtworkUri(song: Song): android.net.Uri? = when {
        song.artworkUri != null ->
            android.net.Uri.parse(ArtworkProvider.artUri(song.id, song.artworkUri))
        // No embedded art extracted, but MediaStore may still hold a cover
        // for the album — and that one is public.
        song.albumId > 0 -> android.net.Uri.parse(
            "content://media/external/audio/albumart/${song.albumId}"
        )
        else -> null
    }

    private companion object {
        /** Matches the mini player's left button (Figma frame 07): previous track for 5 s, then replay. */
        const val MAX_SEEK_TO_PREVIOUS_MS = 5_000L
        const val TAG = "HarmonyPlayback"
        const val STATUS_EVERY_MS = 500L
        const val MAX_RETRIES_PER_ITEM = 1
        const val CORRUPT_HOP_MS = 200L
        const val MAX_HOPS_PER_ITEM = 10
        const val WATCHDOG_EVERY_MS = 1_000L
        const val STALL_AFTER_MS = 3_000L
        const val MAX_NUDGES_PER_ITEM = 5
        /** Marks a song's item that must play from its own file (its Dolby version failed). */
        const val OWN_FILE_KEY = "harmony:own-file"

        /** Errors that mean "this stretch of the file is bad", where hopping past it helps. */
        val CORRUPT_STRETCH_ERRORS = setOf(
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        )
        const val MAX_FAILED_ITEMS_IN_A_ROW = 3
    }
}
