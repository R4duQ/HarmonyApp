package com.harmony.desktop

import com.harmony.desktop.connect.ConnectHost
import com.harmony.desktop.engine.AudioEngine
import com.harmony.desktop.engine.EqConfig
import com.harmony.desktop.library.CoverCache
import com.harmony.desktop.library.LibraryCache
import com.harmony.desktop.library.LibraryScanner
import com.harmony.desktop.library.LocalTrack
import com.harmony.desktop.player.PlayerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Scan progress: songs looked at so far, out of how many. */
data class ScanProgress(val done: Int, val total: Int)

/** Brief live text shown when volume changes on the computer or a synced phone. */
data class VolumeNotice(val text: String, val seq: Long)

/**
 * Everything the desktop app is made of, wired together once: settings,
 * the library, the player and the Connect receiver.
 */
class DesktopApp(
    val settings: SettingsStore,
    val engine: AudioEngine,
    val player: PlayerController,
    val connect: ConnectHost,
    private val libraryCache: LibraryCache,
    private val scanner: LibraryScanner,
    val covers: CoverCache,
    val plays: PlayStats = PlayStats(),
    /** The sound outputs to choose from (Windows' own list; a fixed one in tests). */
    private val outputs: () -> List<String> = { com.harmony.desktop.engine.AudioOutputs.list() },
    /** The phone's songs kept here (Universal Queue cache); null in tests. */
    val cache: com.harmony.core.remote.cache.MediaCache? = null,
    /** This computer's songs for phones; null in tests. */
    val media: com.harmony.desktop.connect.PcMedia? = null,
    /** "Send to phone": the files offered to paired phones; null in tests. */
    val transfers: com.harmony.core.remote.transfer.TransferOutbox? = null,
    /** A phone that plays itself, linked here: what it plays and its buttons. */
    val remote: com.harmony.desktop.connect.PhoneRemote = com.harmony.desktop.connect.PhoneRemote(),
    /** Phones on the USB cable, bridged to Connect with adb; null in tests. */
    val usb: com.harmony.desktop.connect.UsbBridge? = null,
    /** What was listened to, on this computer and on the phone. */
    val history: ListenHistory = ListenHistory(),
    /** Tags, bookmarks and the Rich screens' choices. */
    val user: UserStore = UserStore(),
    /** How long was listened to each day (Listen, "Your listening"). */
    val listening: ListeningLog = ListeningLog(),
    /** Artist stories, credits and lyrics from free sources; null keeps the app offline (tests). */
    val online: com.harmony.desktop.online.OnlineInfo? = null,
) : AutoCloseable {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** What the player bar and Now Playing show: this computer's music, or the linked phone's. */
    val deck = com.harmony.desktop.player.Deck(player, remote, scope)

    /** Stops the music later (Volume and sound, "Sleep timer"). */
    val sleep = SleepTimer(this)

    private val _tracks = MutableStateFlow(libraryCache.load())
    val tracks: StateFlow<List<LocalTrack>> = _tracks.asStateFlow()

    private val _scan = MutableStateFlow<ScanProgress?>(null)
    val scan: StateFlow<ScanProgress?> = _scan.asStateFlow()

    private val _settings = MutableStateFlow(settings.current)
    val settingsFlow: StateFlow<DesktopSettings> = _settings.asStateFlow()

    private val scanLock = Any()
    private var scanJob: Job? = null
    private var referenceJob: Job? = null
    private var pendingRescan = false

    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    private val volumeNoticeSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val _volumeNotice = MutableStateFlow<VolumeNotice?>(null)
    val volumeNotice: StateFlow<VolumeNotice?> = _volumeNotice.asStateFlow()

    private val _sends = MutableStateFlow(transfers?.entries() ?: emptyList())

    /** Everything sent to phones, as it stands (the phone's last word on each file). */
    val sends: StateFlow<List<com.harmony.core.remote.transfer.OutboxEntry>> = _sends.asStateFlow()

    init {
        transfers?.onChange = { _sends.value = transfers.entries() }
        engine.volume = settings.current.volume
        player.crossfadeSeconds = settings.current.crossfadeSeconds
        player.setVolumeOf = { settings.current.volume }
        // A phone turned this computer up or down: the slider, number and live text follow.
        player.onRemoteVolume = { v ->
            val clamped = v.coerceIn(0f, 1f)
            _muted.value = false
            update { it.copy(volume = clamped) }
            val pct = kotlin.math.round(clamped * 100f).toInt().coerceIn(0, 100)
            val phoneName = player.nowPlaying.value?.fromPhone ?: "phone"
            postVolumeNotice("Volum PC: $pct% · de pe $phoneName")
        }
        // A linked phone changed its own volume: show live synced text on the PC.
        remote.onPhoneVolume = { phoneName, v ->
            val pct = kotlin.math.round(v.coerceIn(0f, 1f) * 100f).toInt().coerceIn(0, 100)
            postVolumeNotice("Volum $phoneName: $pct% · schimbat pe telefon")
        }
        engine.eq = settings.current.eq
        loadReference(settings.current.eq.studio.sideFile)
        countPlays()
        recordHistory()
    }

    /**
     * A song of the computer's own counts as played once it has played for
     * half a minute (or to its end, if shorter).
     */
    private fun countPlays() {
        scope.launch {
            var counted: String? = null
            while (true) {
                kotlinx.coroutines.delay(1_000)
                val np = player.nowPlaying.value
                if (np == null || np.fromPhone != null) continue
                if (np.key == counted) continue
                val playing = engine.state.value.status == com.harmony.desktop.engine.EngineStatus.PLAYING
                val enough = minOf(PLAYED_AFTER_MS, (np.durationMs - 1_000).coerceAtLeast(1_000))
                if (playing && engine.positionMs() >= enough) {
                    counted = np.key
                    plays.record(np.key)
                }
            }
        }
    }

    /**
     * Whatever shows as playing (this computer's songs, a phone's through
     * Connect, a linked phone's in its own headphones) goes into the history
     * once it has played for [HEARD_AFTER_MS].
     */
    private fun recordHistory() {
        scope.launch {
            var key: String? = null
            var heard = 0L
            var done = false
            while (true) {
                kotlinx.coroutines.delay(1_000)
                val np = deck.nowPlaying.value ?: continue
                if (np.key != key) { key = np.key; heard = 0; done = false }
                if (!deck.playing.value) continue
                listening.heard(1)
                if (done) continue
                heard += 1_000
                if (heard >= minOf(HEARD_AFTER_MS, (np.durationMs - 1_000).coerceAtLeast(1_000))) {
                    done = true
                    if (user.current.flag("saveHistory", true)) history.record(ListenHistory.of(np))
                    listening.played()
                }
            }
        }
    }

    fun isFavorite(path: String): Boolean = path in _settings.value.favorites

    fun toggleFavorite(path: String) = update { s ->
        s.copy(favorites = if (path in s.favorites) s.favorites - path else s.favorites + path)
    }

    fun toggleMute() {
        val m = !_muted.value
        _muted.value = m
        player.setOutputVolume(if (m) 0f else settings.current.volume)
    }

    fun rescan() {
        synchronized(scanLock) {
            if (scanJob != null) {
                pendingRescan = true
                return
            }
            launchScanLocked()
        }
    }

    private fun launchScanLocked() {
        pendingRescan = false
        scanJob = scope.launch(Dispatchers.IO) {
            var completedNormally = false
            try {
                while (true) {
                    val folders = settings.current.folders.map(::File)
                    val known = _tracks.value.associateBy { it.path }
                    val found = scanner.scan(folders, known) { done, total -> _scan.value = ScanProgress(done, total) }
                    val sorted = found.sortedWith(
                        compareBy(
                            { it.artist.lowercase(java.util.Locale.ROOT) },
                            { it.album.lowercase(java.util.Locale.ROOT) },
                            { it.discNumber ?: 0 },
                            { it.trackNumber ?: 0 },
                            { it.title.lowercase(java.util.Locale.ROOT) },
                        ),
                    )
                    _tracks.value = sorted
                    libraryCache.save(sorted)
                    val again = synchronized(scanLock) {
                        if (pendingRescan) {
                            pendingRescan = false
                            true
                        } else {
                            _scan.value = null
                            scanJob = null
                            completedNormally = true
                            false
                        }
                    }
                    if (!again) break
                }
            } finally {
                if (!completedNormally) {
                    synchronized(scanLock) {
                        if (scanJob === coroutineContext[Job]) {
                            _scan.value = null
                            scanJob = null
                            if (pendingRescan && scope.coroutineContext[Job]?.isActive == true) {
                                launchScanLocked()
                            }
                        }
                    }
                }
            }
        }
    }

    fun addFolder(folder: File) {
        update { s -> s.copy(folders = (s.folders + folder.absolutePath).distinct()) }
        rescan()
    }

    fun removeFolder(path: String) {
        update { s -> s.copy(folders = s.folders - path) }
        rescan()
    }

    fun setEq(eq: EqConfig) {
        val previous = engine.eq.studio.sideFile
        engine.eq = eq
        update { it.copy(eq = eq) }
        if (eq.studio.sideFile != previous) loadReference(eq.studio.sideFile)
    }

    private fun loadReference(path: String) {
        referenceJob?.cancel()
        engine.setReference(null, if (path.isEmpty()) "" else "Loading WAV…")
        if (path.isEmpty()) return
        referenceJob = scope.launch(Dispatchers.IO) {
            val wave = runCatching {
                val file = java.io.File(path)
                require(file.isAbsolute && !path.startsWith("\\\\") && file.isFile)
                file.inputStream().use { com.harmony.core.model.StudioWave.read(it) }
            }.getOrNull()
            if (engine.eq.studio.sideFile != path || !coroutineContext[kotlinx.coroutines.Job]!!.isActive) return@launch
            engine.setReference(wave, if (wave != null) "WAV · ${wave.rate} Hz · ${"%.1f".format(java.util.Locale.US, wave.durationMs / 1000.0)} s"
                else "Reference unavailable · using Main. Select a readable, shorter PCM WAV.")
        }
    }

    fun setVolume(v: Float) {
        val clamped = v.coerceIn(0f, 1f)
        _muted.value = false
        player.setOutputVolume(clamped)
        update { it.copy(volume = clamped) }
        val pct = kotlin.math.round(clamped * 100f).toInt().coerceIn(0, 100)
        val suffix = if (player.nowPlaying.value?.fromPhone != null) " · sincronizat cu telefonul" else ""
        postVolumeNotice("Volum PC: $pct%$suffix")
    }

    /** Sets the linked phone's media volume from this computer and shows live text feedback. */
    fun setPhoneVolume(v: Float) {
        val clamped = v.coerceIn(0f, 1f)
        if (!deck.setPhoneVolume(clamped)) return
        val pct = kotlin.math.round(clamped * 100f).toInt().coerceIn(0, 100)
        val phoneName = deck.nowPlaying.value?.fromPhone ?: "telefon"
        postVolumeNotice("Volum $phoneName: $pct% · din PC")
    }

    private fun postVolumeNotice(text: String) {
        _volumeNotice.value = VolumeNotice(text, volumeNoticeSeq.incrementAndGet())
    }

    fun setDarkTheme(dark: Boolean) = update { it.copy(darkTheme = dark) }

    /** How long songs fade into each other here (0: none); a phone playing here uses its own. */
    fun setCrossfade(seconds: Int) {
        val s = seconds.coerceIn(0, 12)
        player.crossfadeSeconds = s
        update { it.copy(crossfadeSeconds = s) }
    }

    /** How much disk the phone's songs kept here may take (GB). Applies to the next download. */
    fun setCacheLimit(gb: Int) {
        update { it.copy(cacheLimitGb = gb.coerceIn(1, 100)) }
        // A lower limit frees the space now, not at the next download.
        cache?.let { c -> Thread({ c.trim() }, "harmony-cache-trim").apply { isDaemon = true }.start() }
    }

    /** Universal Queue (beta). Off, the phone's link ends at its next request and the phone keeps its own queue. */
    fun setSharedQueue(on: Boolean) {
        update { it.copy(sharedQueue = on) }
        if (!on) player.sharedQueue(null)
    }

    /** The phones paired with this computer: token -> name. */
    fun pairedPhones(): Map<String, String> = connect.state.value.phones

    /**
     * Sends [tracks] to the paired phone of [token] for good ("Send to phone"):
     * the original files, which it saves in its library. Songs in a format the
     * phone can't play go only with [includeUnsupported]. Returns the send's
     * id, or null when nothing was left to send.
     */
    fun sendToPhone(token: String, tracks: List<LocalTrack>, includeUnsupported: Boolean): String? {
        val box = transfers ?: return null
        val phone = pairedPhones()[token] ?: return null
        val files = tracks.distinctBy { it.path }
            .filter { File(it.path).isFile }
            .filter { includeUnsupported || com.harmony.desktop.connect.PcMedia.phoneCanPlay(it) }
            .map {
                com.harmony.core.remote.transfer.OutgoingFile(
                    path = it.path, title = it.title, artist = it.artist, album = it.album, durationMs = it.durationMs,
                    mime = com.harmony.desktop.connect.PcMedia.contentTypeOf(File(it.path).extension),
                    playableOnPhone = com.harmony.desktop.connect.PcMedia.phoneCanPlay(it),
                )
            }
        if (files.isEmpty()) return null
        return box.create(token, phone, settings.current.pcId, settings.current.pcName, files)
    }

    fun cancelSend(id: String) = transfers?.cancel(id)
    fun retrySend(id: String) = transfers?.retry(id)
    fun removeSend(id: String) = transfers?.remove(id)

    /** The sound outputs there are now (asks Windows: call it off the UI thread). */
    fun outputDevices(): List<String> = outputs()

    /** Plays through [name] from now on (null: Windows' default); what plays carries on there. */
    fun setOutputDevice(name: String?) {
        if (settings.current.outputDevice == name) return
        update { it.copy(outputDevice = name) }
        engine.reopenOutput()
    }

    /** Plays at [rate] from the next start (the sound shaping is built for one rate). */
    fun setOutputRate(rate: Int) {
        if (rate in OUTPUT_RATES) update { it.copy(outputRate = rate) }
    }

    private fun update(change: (DesktopSettings) -> DesktopSettings) {
        _settings.value = settings.update(change)
    }

    /** Saves first, then lets go of everything; a step that fails doesn't stop the ones after it. */
    override fun close() {
        listOf<() -> Unit>(
            { settings.flush() }, { user.flush() }, { plays.flush() }, { listening.save() }, { history.flush() },
            { connect.close() }, { cache?.close() }, { media?.close() }, { transfers?.close() }, { engine.shutdown() },
            // Pairing by cable asks adb, which can take seconds: last, when nothing is left to lose.
            { usb?.close() },
            { scope.cancel() },
        ).forEach { step ->
            runCatching(step).onFailure { java.util.logging.Logger.getLogger("com.harmony").log(java.util.logging.Level.WARNING, "closing", it) }
        }
        // Anything the last songs and phones changed while closing.
        runCatching { settings.flush() }
        runCatching { history.flush() }
    }

    companion object {
        const val PLAYED_AFTER_MS = 30_000L
        const val HEARD_AFTER_MS = 10_000L

        fun create(): DesktopApp {
            val settings = SettingsStore()
            val engine = AudioEngine({ com.harmony.desktop.engine.JavaSoundSink { settings.current.outputDevice } }, sampleRate = settings.current.outputRate)
            // The temporary folder the first Connect cache used: emptied for good.
            runCatching { java.io.File(System.getProperty("java.io.tmpdir"), "harmony-connect").deleteRecursively() }
            val cache = com.harmony.core.remote.cache.MediaCache(
                AppDirs.connectCache,
                limits = { com.harmony.core.remote.cache.CacheLimits(maxBytes = settings.current.cacheLimitGb * 1024L * 1024 * 1024) },
                log = { java.util.logging.Logger.getLogger("com.harmony.cache").info(it) },
            )
            // The library, once the app holds it (the songs offered to phones come from it).
            var library: () -> List<LocalTrack> = { emptyList() }
            val media = com.harmony.desktop.connect.PcMedia(
                tracks = { library() },
                converted = AppDirs.connectConverted,
                log = { java.util.logging.Logger.getLogger("com.harmony.connect").info(it) },
            )
            val player = PlayerController(engine, cache, pcId = settings.current.pcId, localFile = media::file)
            val transfers = com.harmony.core.remote.transfer.TransferOutbox(
                AppDirs.transfers,
                log = { java.util.logging.Logger.getLogger("com.harmony.transfer").info(it) },
            )
            // The shared queue lives as long as the app; it is offered to phones only while switched on.
            val sharedQueue = com.harmony.core.remote.queue.QueueService(onChange = { state, _ -> player.sharedQueue(state) })
            // The phone link: a phone that plays itself shows here, live, and takes this computer's presses.
            val remote = com.harmony.desktop.connect.PhoneRemote()
            val links = com.harmony.core.remote.PhoneLinks(
                log = { java.util.logging.Logger.getLogger("com.harmony.connect").info(it) },
                onChange = remote::changed,
            )
            remote.links = links
            lateinit var connect: ConnectHost
            val usb = com.harmony.desktop.connect.UsbBridge(httpPort = { connect.state.value.port })
            connect = ConnectHost(
                pcId = settings.current.pcId,
                pcName = { settings.current.pcName },
                renderer = player,
                initialPhones = settings.current.phones,
                savePhones = { phones -> settings.update { it.copy(phones = phones) } },
                queue = { sharedQueue.takeIf { settings.current.sharedQueue } },
                // Offered with the shared queue: phones only ask for songs it has given them.
                media = { id -> if (settings.current.sharedQueue) media(id) else com.harmony.core.remote.ServedMedia.Missing },
                transfers = transfers,
                links = links,
                prepareUsbPort = usb::prepareFiles,
            )
            // Edits made in the queue panel: the computer is the coordinator, so they go straight in.
            player.onSharedEdit = { op ->
                if (settings.current.sharedQueue) {
                    sharedQueue.submit(
                        com.harmony.core.remote.queue.QueueCommand(java.util.UUID.randomUUID().toString(), settings.current.pcId, op, sharedQueue.state.epoch),
                    )
                }
            }
            val user = UserStore(java.io.File(AppDirs.root, "user.json"))
            val app = DesktopApp(settings, engine, player, connect, LibraryCache(AppDirs.library), LibraryScanner(), CoverCache(AppDirs.covers), cache = cache, media = media, transfers = transfers, remote = remote,
                usb = usb,
                user = user,
                listening = ListeningLog(java.io.File(AppDirs.root, "listening.json")),
                online = com.harmony.desktop.online.OnlineInfo(java.io.File(AppDirs.root, "online")) { user.current.flag("onlineLookups", true) },
            )
            library = { app.tracks.value }
            connect.start()
            usb.start()
            app.rescan()
            return app
        }
    }
}
