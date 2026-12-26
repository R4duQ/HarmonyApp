package com.harmony.playback.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.IBinder
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.harmony.playback.service.connect.ConnectPlayer
import com.harmony.playback.service.connect.ConnectSession
import com.harmony.playback.service.controller.PlaybackConnection
import com.harmony.playback.service.player.HarmonyPlayer
import com.harmony.playback.service.session.AutoDiagnostics
import com.harmony.playback.service.session.BrowserBindingTracker
import com.harmony.playback.service.session.BrowserBindingTracker.TaskRemovedAction
import com.harmony.playback.service.session.HarmonyMediaLibraryCallback
import com.harmony.playback.service.timer.SleepTimer
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Foreground playback service.
 *
 * Why [MediaLibraryService] and not plain MediaSessionService: the library
 * variant is what exposes a browsable content tree to Android Auto, Wear, and
 * Bluetooth AVRCP browsers. The browse tree itself is fed by the library
 * repository (arrives in Phase 4); until then [HarmonyMediaLibraryCallback]
 * serves an empty root so Auto connects cleanly.
 *
 * Media3 gives us for free once the session exists:
 *  - media notification with seek/skip actions + artwork
 *  - lock screen / AOD controls (via the notification on API 29+)
 *  - headset and Bluetooth media button routing
 *  - resumption of the last session after process death (playback resumption)
 *
 * The service runs in the main process. A separate :playback process was
 * considered (memory isolation) and rejected: it forces every repository the
 * browse tree needs into IPC-safe form, and modern LMK pressure on a lean
 * player service is low. Revisit only if field data shows OOM kills.
 */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class PlaybackService : MediaLibraryService() {

    @Inject lateinit var harmonyPlayer: HarmonyPlayer
    @Inject lateinit var callback: HarmonyMediaLibraryCallback
    @Inject lateinit var sleepTimer: SleepTimer
    @Inject lateinit var settingsRepository: com.harmony.core.datastore.SettingsRepository
    @Inject lateinit var albumJourneys: com.harmony.domain.library.repository.AlbumJourneyRepository
    @Inject lateinit var audioOutput: com.harmony.playback.service.player.AudioOutputMonitor
    @Inject lateinit var connect: ConnectSession

    // Lazy: only touched when the app is swiped away, and the service must
    // not be the thing that decides when the in-app connection gets built.
    @Inject lateinit var playbackConnection: dagger.Lazy<PlaybackConnection>

    /** Whether Android Auto (a legacy MediaBrowser) is attached. See the class. */
    private val browserBindings = BrowserBindingTracker(MEDIA_BROWSER_ACTION)

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaSession: MediaLibrarySession? = null
    private var sessionPlayer: ConnectPlayer? = null
    private var albumListening: AlbumListeningMonitor? = null

    /** Cached value of [com.harmony.core.datastore.UserSettings.keepPlayingAfterSwipe] to avoid blocking on swipe. */
    @Volatile private var cachedKeepPlayingAfterSwipe: Boolean? = null

    /** Last snapshot actually written, so the periodic save can skip no-ops. */
    private var lastSavedState: Triple<List<Long>, Int, Long>? = null

    override fun onCreate() {
        AutoDiagnostics.init(this)
        val createStart = android.os.SystemClock.elapsedRealtime()
        super.onCreate()
        // The session sees the phone's player through ConnectPlayer, which
        // answers for the computer while the music plays on one (Harmony Connect).
        val player = harmonyPlayer.player
        val connectPlayer = ConnectPlayer(player, connect)
        sessionPlayer = connectPlayer
        connect.attach(player, connectPlayer)
        val sessionBuilder = MediaLibrarySession.Builder(this, connectPlayer, callback)
            .setId(SESSION_ID)
        packageManager.getLaunchIntentForPackage(packageName)?.let { launchIntent ->
            sessionBuilder.setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    launchIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
        mediaSession = sessionBuilder.build()
        AutoDiagnostics.log("session ready · ${android.os.SystemClock.elapsedRealtime() - createStart} ms (injection + player + session)")
        serviceScope.launch {
            settingsRepository.settings.collect { cachedKeepPlayingAfterSwipe = it.keepPlayingAfterSwipe }
        }
        startPeriodicStateSaving()
        albumListening = AlbumListeningMonitor(connectPlayer, albumJourneys).also { it.start() }
        // Through the session's player, so it also pauses a computer playing over Connect.
        sleepTimer.attach(connectPlayer, serviceScope)
        callback.attach(harmonyPlayer, sleepTimer)
        // Into the foreground when a paused song moves to a computer, out of it when the pause has lasted.
        // While playing, Media3 sees to it itself.
        serviceScope.launch {
            connect.held.drop(1).collect {
                mediaSession?.takeIf { isSessionAdded(it) && !it.player.playWhenReady }?.let { onUpdateNotification(it, false) }
            }
        }
    }

    /**
     * Media3 leaves the foreground at every pause; with the music on a computer
     * the phone stays reachable for a while after one ([ConnectSession.held]).
     */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        if (!startInForegroundRequired && connect.held.value) {
            try {
                return super.onUpdateNotification(session, true)
            } catch (e: IllegalStateException) {
                // Android 12+ doesn't let every background app in; the pause is then as Media3 has it.
                AutoDiagnostics.log("no foreground for the pause: ${e.javaClass.simpleName}")
            }
        }
        super.onUpdateNotification(session, startInForegroundRequired)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaSession

    override fun onBind(intent: Intent?): IBinder? {
        val binder = super.onBind(intent)
        browserBindings.onBind(intent?.action, bound = binder != null)
        AutoDiagnostics.log("bind ${intent?.action} · binder=${binder != null}")
        return binder
    }

    override fun onRebind(intent: Intent?) {
        super.onRebind(intent)
        browserBindings.onRebind(intent?.action)
        AutoDiagnostics.log("rebind ${intent?.action}")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        val wantsRebind = browserBindings.onUnbind(intent?.action)
        AutoDiagnostics.log("unbind ${intent?.action}")
        return super.onUnbind(intent) || wantsRebind
    }

    /**
     * User swiped the app away from recents: by design (per-user preference,
     * not a bug) Harmony behaves like a podcast app here, not like Spotify —
     * playback STOPS, but exactly where it stopped is saved first, so
     * reopening the app restores the same queue, song, and position
     * (without auto-playing) instead of starting fresh.
     */
    /**
     * Reads the current queue/position off the player. Must be called on the
     * main thread (ExoPlayer requirement).
     */
    private fun snapshot(): Triple<List<Long>, Int, Long>? {
        val player: Player = sessionPlayer ?: harmonyPlayer.player
        val all = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        // Only library songs are saved (a computer's songs in the queue are not kept across a
        // restart): the index counts those before the song playing, and a computer's song
        // playing hands its place to the next library song, from its start.
        val ids = all.mapNotNull { it.toLongOrNull() }
        if (ids.isEmpty()) return null
        val current = player.currentMediaItemIndex.coerceIn(0, all.lastIndex)
        val index = all.take(current).count { it.toLongOrNull() != null }.coerceAtMost(ids.lastIndex)
        val position = if (all[current].toLongOrNull() != null) player.currentPosition.coerceAtLeast(0) else 0L
        return Triple(ids, index, position)
    }

    /**
     * Continuously persists playback position while the service is alive.
     *
     * onTaskRemoved alone is not enough: when music is playing in the
     * background, Android frequently keeps this service running after the
     * user swipes the app away, so onTaskRemoved never fires — nothing gets
     * saved, and the next launch restores whatever stale state was written
     * the last time the service actually died (typically the first song of
     * the session). Saving on a timer means the stored state is never more
     * than [SAVE_INTERVAL_MS] out of date, no matter how the app ends.
     */
    private fun startPeriodicStateSaving() {
        serviceScope.launch {
            while (isActive) {
                delay(SAVE_INTERVAL_MS)
                val snap = snapshot() ?: continue
                // A DataStore write is a whole-file rewrite plus an fsync.
                // Doing that every five seconds for as long as the service
                // lives — including while paused, when nothing moves, and the
                // service can sit paused for hours — is pure battery and flash
                // wear. Only write when the stored state would actually
                // differ; while playing the position moves every tick, so the
                // guard costs nothing where the saving matters.
                if (snap == lastSavedState) continue
                val (ids, index, position) = snap
                settingsRepository.saveLastPlaybackState(ids, index, position)
                lastSavedState = snap
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val localPlayer = harmonyPlayer.player
        val effectivePlayer: Player = sessionPlayer ?: localPlayer
        val snap = snapshot()
        val ids = snap?.first ?: emptyList()
        val index = snap?.second ?: 0
        val position = snap?.third ?: 0L
        val carConnected = audioOutput.carConnected
        AutoDiagnostics.log("app swiped away · legacy browser bound=${browserBindings.carBrowserBound} · car controller=$carConnected")
        if (browserBindings.onTaskRemoved(carConnected) == TaskRemovedAction.KEEP_SESSION ||
            keepPlayingAfterSwipe(effectivePlayer)
        ) {
            // Android Auto is attached. Swiping the app away is a gesture on
            // the PHONE's screen; the car is a separate client of this same
            // session and is still using it. Tearing the session down here
            // stopped the car's playback, cleared its queue and dropped the
            // foreground state out from under the car's connection, leaving
            // the process for the OS to freeze or kill while the car was
            // still attached. Save the position and leave the session
            // exactly as it is; it ends normally after the car disconnects.
            //
            // The same when the listener chose "Keep playing after closing
            // the app" and music is playing: the notification stays because
            // the music does, and it is the way back to it.
            if (ids.isNotEmpty()) {
                serviceScope.launch { settingsRepository.saveLastPlaybackState(ids, index, position) }
            }
            return
        }
        effectivePlayer.pause()
        if (ids.isNotEmpty() && snap != lastSavedState) {
            // Blocking ON PURPOSE. The original version launched this on
            // serviceScope, but stopSelf() below triggers onDestroy(), which
            // cancels serviceScope — killing the async DataStore write before
            // it flushed. Net effect: state was saved successfully once and
            // then never again, so every relaunch restored that same stale
            // first session no matter what had actually been playing.
            //
            // The process is being torn down anyway, so briefly blocking here
            // is correct: there is no later frame to be janky. The timeout is
            // a safety valve so a wedged write can never hang teardown.
            runBlocking {
                withTimeoutOrNull(SAVE_TIMEOUT_MS) {
                    settingsRepository.saveLastPlaybackState(ids, index, position)
                }
            }
            lastSavedState = snap
        }
        // pause() alone leaves the player in STATE_READY holding a queue,
        // and Media3 keeps posting the media notification for exactly that
        // state — a paused, resumable session. stopSelf() then doesn't
        // clear it either, because the session is still alive and still
        // describes something playable. That's why the notification sat
        // there after the app was swiped away, looking like it was still
        // running.
        //
        // stop() drops the player to STATE_IDLE and clearMediaItems()
        // leaves it with nothing to describe, which is what actually
        // retires the notification. Safe to do here only because the
        // snapshot was taken and written above — and because snapshot()
        // returns null on an empty queue, so onDestroy's own save below
        // can't come back and overwrite that good state with an empty one.
        localPlayer.stop()
        localPlayer.clearMediaItems()
        // Media3's notification manager forgets the session first, so no
        // update still queued for it (the stop and the cleared queue above
        // each post one) can post the notification again after it is gone.
        mediaSession?.takeIf(::isSessionAdded)?.let(::removeSession)
        // Explicit, rather than trusting stopSelf() to tear the foreground
        // down: the service may be stopped but not yet destroyed, and the
        // notification outlives that gap. Platform constant rather than
        // ServiceCompat — androidx.core isn't a declared dependency of this
        // module, and minSdk is 29, so STOP_FOREGROUND_REMOVE is always
        // there.
        stopForeground(STOP_FOREGROUND_REMOVE)
        cancelPlaybackNotification()
        // stopSelf() cannot destroy a service that still has clients bound,
        // and the app's own MediaController (PlaybackConnection) stays bound
        // for the life of the process. Without letting go of it the service
        // was never destroyed here — it lingered stopped, empty and out of
        // the foreground (the "stopped but not yet destroyed" gap above),
        // and that half-dead session is what Android Auto found the next
        // time it connected.
        // Releasing it lets onDestroy run now; the app reconnects on its
        // own the next time the Activity starts.
        playbackConnection.get().releaseConnection()
        stopSelf()
    }

    /**
     * "Smart close": the listener asked for music to keep playing when the
     * app is swiped away, and it is playing now. A paused player is closed
     * either way ("strict close" for everything else).
     */
    private fun keepPlayingAfterSwipe(player: Player): Boolean {
        val playing = player.playWhenReady &&
            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
        if (!playing) return false
        cachedKeepPlayingAfterSwipe?.let { return it }
        return runCatching {
            runBlocking {
                withTimeoutOrNull(SETTINGS_TIMEOUT_MS) { settingsRepository.settings.first().keepPlayingAfterSwipe }
            }
        }.getOrNull() == true
    }

    /**
     * Fail-safe: removes Media3's playback notification by its id (the
     * default provider's), in case the platform kept it after the service
     * left the foreground. A no-op when it is already gone.
     */
    private fun cancelPlaybackNotification() {
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.cancel(DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID)
        }
    }

    override fun onDestroy() {
        AutoDiagnostics.log("service destroyed")
        // Last-chance save for the path where the service is destroyed
        // WITHOUT onTaskRemoved (system reclaiming memory, stopSelf from
        // elsewhere). Share a single bounded timeout across state save and
        // album listening flush so teardown never chains multiple blocking waits.
        val teardownDeadline = android.os.SystemClock.elapsedRealtime() + SAVE_TIMEOUT_MS
        runCatching {
            val snap = snapshot()
            if (snap != null && snap != lastSavedState) {
                val (ids, index, position) = snap
                val remaining = (teardownDeadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                if (remaining > 0L) {
                    runBlocking {
                        withTimeoutOrNull(remaining) {
                            settingsRepository.saveLastPlaybackState(ids, index, position)
                        }
                    }
                    lastSavedState = snap
                }
            }
        }
        val flushRemaining = (teardownDeadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        albumListening?.stop(timeoutMs = flushRemaining)
        sleepTimer.detach()
        connect.detach()
        callback.close()
        audioOutput.resetCarConnections()
        // Teardown order: the player first (it stops feeding the session and
        // the notification), then the session (which takes its notification
        // with it), then what only the player used. Nothing here is left
        // holding the service: the scope's coroutines are cancelled and the
        // output monitor's device callback is unregistered.
        mediaSession?.run {
            player.stop()
            player.release()
            if (isSessionAdded(this)) removeSession(this)
            release()
        }
        mediaSession = null
        sessionPlayer = null
        // The native EQ engines (C++), the output monitor's AudioDeviceCallback and the analyser.
        harmonyPlayer.release()
        serviceScope.cancel()
        cancelPlaybackNotification()
        super.onDestroy()
    }

    private companion object {
        const val SESSION_ID = "harmony_session"
        const val SAVE_TIMEOUT_MS = 2_000L
        const val SETTINGS_TIMEOUT_MS = 500L
        const val SAVE_INTERVAL_MS = 5_000L

        /** The action Android Auto binds with (MediaBrowserServiceCompat.SERVICE_INTERFACE). */
        const val MEDIA_BROWSER_ACTION = "android.media.browse.MediaBrowserService"
    }
}

