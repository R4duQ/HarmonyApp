package com.harmony.app

import android.util.Log
import com.harmony.core.common.crash.DiagnosticsLog
import com.harmony.core.model.QueueEntryInfo
import com.harmony.core.model.QueueOrigin
import com.harmony.core.model.Song
import com.harmony.core.remote.ConnectClient
import com.harmony.core.remote.queue.MediaRef
import com.harmony.core.remote.queue.MirrorItem
import com.harmony.core.remote.queue.Origin
import com.harmony.core.remote.queue.QueueLink
import com.harmony.core.remote.queue.QueueFollower
import com.harmony.core.remote.queue.QueueMirror
import com.harmony.core.remote.queue.QueuePlayer
import com.harmony.core.remote.queue.QueueReplica
import com.harmony.domain.playback.PlaybackController
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.RemoteSongs
import com.harmony.playback.service.connect.RemoteMedia
import com.harmony.domain.shuffle.SmartQueueManager
import com.harmony.playback.service.connect.ConnectSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Universal Queue, stage 3b: while the phone plays on a computer, or plays
 * itself with a computer linked ([com.harmony.playback.service.connect.PhoneLink]),
 * its queue and the queue the computer shares stay in step ([QueueLink], [QueueFollower]):
 *
 *  - the phone's queue is mirrored to the computer, which shows all of it, each
 *    entry as what it is on the phone (stage 5): its own id, the user's or Smart
 *    Shuffle's or the list's, moved by the user or not;
 *  - edits made on the computer (play next, up, down, remove, play) go into the
 *    phone's player first, through the same checked calls as the phone's own
 *    queue sheet (the song expected must still be where it was).
 *
 * The phone stays the truth: an edit its player refuses is undone in the
 * shared queue, never forced. A computer without the shared queue answers 404
 * and the link stops quietly; a lost link only stops the sharing (the music
 * goes on as it does without it).
 */
@Singleton
class ConnectQueueBridge @Inject constructor(
    private val connect: ConnectSession,
    private val playback: PlaybackController,
    private val queueManager: SmartQueueManager,
    private val remoteMedia: RemoteMedia,
    private val phoneLink: com.harmony.playback.service.connect.PhoneLink,
) {
    private data class Player(val queue: List<Song>, val index: Int, val playNext: Int, val entries: List<QueueEntryInfo>)

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.Default) {
            // Playing on a computer (Connect), or playing here with a computer linked: the same sharing.
            combine(connect.queueClient, phoneLink.queueClient) { playingThere, linked -> playingThere ?: linked }
                .distinctUntilChanged()
                .collectLatest { client ->
                    if (client != null) {
                        try {
                            mirror(client)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e(TAG, "Queue mirror failed", e)
                            DiagnosticsLog.error("CONNECT", "queue mirror failed", e)
                        }
                    }
                }
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun mirror(client: ConnectClient) {
        val device = connect.deviceId
        // Bumped by every change of the shared queue as this phone sees it, so the
        // mirror looks again (its first copy arriving, an answer coming back).
        val sharedChanged = MutableStateFlow(0)
        val linkEnded = MutableStateFlow(false)
        val link = QueueLink(
            client,
            QueueReplica(device),
            onChange = { sharedChanged.update { it + 1 } },
            onState = { state ->
                if (state == QueueLink.State.ENDED || state == QueueLink.State.UNSUPPORTED) {
                    linkEnded.value = true
                }
            },
            log = { com.harmony.playback.service.connect.ConnectDiagnostics.log("queue: $it") },
        ).start()
        val follower = QueueFollower(link, QueueMirror(device))
        val player = phonePlayer(client)
        val players = playback.playerState
            .map { Player(it.queue, it.queueIndex, it.playNextCount, it.entries) }
            .distinctUntilChanged()
        try {
            combine(players, sharedChanged, linkEnded) { p, _, ended -> p to ended }
                .takeWhile { (_, ended) -> !ended && !link.isTerminal() }
                .map { (p, _) -> p }
                .debounce(MIRROR_DELAY_MS)
                .collect { p ->
                    if (link.isTerminal()) return@collect
                    // Not in step with the computer yet: its first answer brings us back here.
                    if (link.replica.revision < 0) return@collect
                    try {
                        var now = p
                        // The computer's edits first; once the player shows them, the mirror (at most one more round).
                        repeat(2) {
                            if (link.isTerminal()) return@collect
                            val picks = snapshotPicksIfNeeded(now)
                            if (!follower.step(items(now, device, picks), now.index, player)) return@collect
                            now = withTimeoutOrNull(EDIT_WAIT_MS) { players.first { it != now } } ?: return@collect
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Queue mirror step failed", e)
                        DiagnosticsLog.error("CONNECT", "queue mirror step failed", e)
                    }
                }
        } finally {
            link.close()
        }
    }

    private fun QueueLink.isTerminal(): Boolean =
        state == QueueLink.State.ENDED || state == QueueLink.State.UNSUPPORTED

    /** Captures Smart Shuffle pick ids on the main thread only in the rare fallback where entries lack provenance. */
    private suspend fun snapshotPicksIfNeeded(p: Player): Set<Long> {
        if (p.entries.size == p.queue.size) return emptySet()
        return withContext(Dispatchers.Main.immediate) {
            p.queue.mapNotNullTo(HashSet()) { song -> song.id.takeIf { queueManager.isPick(it) } }
        }
    }

    /** The phone's player taking the computer's edits, each checked against the song expected there. */
    private fun phonePlayer(client: ConnectClient) = object : QueuePlayer {
        override suspend fun move(from: Int, to: Int, mediaKey: String) =
            withContext(Dispatchers.Main.immediate) {
                playback.moveQueueItem(from, to, songOf(mediaKey))
            }

        override suspend fun remove(index: Int, mediaKey: String) =
            withContext(Dispatchers.Main.immediate) {
                playback.removeQueueItem(index, songOf(mediaKey))
            }

        override suspend fun play(index: Int, mediaKey: String): Boolean =
            withContext(Dispatchers.Main.immediate) {
                if (playback.playerState.value.queue.getOrNull(index)?.id != songOf(mediaKey)) return@withContext false
                queueManager.playQueueItem(index)
                true
            }

        /**
         * A song of the computer's library put in from there (stage 6): into the
         * player as the user's, never into the phone's library. Only the computer
         * the phone plays on now can give it (its address and this phone's token).
         */
        override suspend fun insert(at: Int, media: MediaRef, next: Boolean): Boolean {
            val pc = connect.state.value.active?.id
                ?: (phoneLink.status.value as? com.harmony.domain.playback.PhoneLinkStatus.Linked)?.computerId
                ?: return false
            if (media.home != pc || RemoteSongs.homeOf(media.contentKey) != pc) return false
            val token = client.token ?: return false
            remoteMedia.register(media.contentKey, com.harmony.core.remote.Connect.mediaUrl(client.host, client.port, media.localId, token))
            val song = RemoteSongs.song(media.contentKey, media.title, media.artist, media.album, media.durationMs)
            withContext(Dispatchers.Main.immediate) {
                if (next) playback.addNext(song) else playback.insertQueueItem(at, song)
            }
            return true
        }
    }

    /**
     * The song id in a content key made by [items] ("dev:<device>:<song id>",
     * "dev:<device>:ytm:<video id>" for an online recommendation), or of a
     * computer's song.
     */
    private fun songOf(mediaKey: String): Long = when {
        RemoteSongs.isRemoteKey(mediaKey) -> RemoteSongs.idFor(mediaKey)
        ":${OnlineSongs.KEY_PREFIX}" in mediaKey -> OnlineSongs.idFor(OnlineSongs.KEY_PREFIX + mediaKey.substringAfterLast(':'))
        else -> mediaKey.substringAfterLast(':').toLongOrNull() ?: Long.MIN_VALUE
    }

    /**
     * The phone's queue as the mirror sees it: each entry with the player's own
     * id and provenance, the Play next run first in line. Without provenance
     * (not expected) it is guessed as before: the run as the user's, Smart
     * Shuffle's picks as automatic.
     */
    private fun items(p: Player, device: String, picks: Set<Long>): List<MirrorItem> {
        val runEnd = p.index + p.playNext
        val known = p.entries.size == p.queue.size
        return p.queue.mapIndexed { i, song ->
            val queued = i in (p.index + 1)..runEnd
            val info = p.entries.getOrNull(i)?.takeIf { known }
            val origin = when {
                info != null -> when (info.origin) {
                    QueueOrigin.LIST -> Origin.LIST
                    QueueOrigin.MANUAL -> Origin.MANUAL
                    QueueOrigin.AUTO -> Origin.AUTO
                }
                queued -> Origin.MANUAL
                song.id in picks -> Origin.AUTO
                else -> Origin.LIST
            }
            val remote = RemoteSongs.keyOf(song.uri)
            // An online recommendation is the phone's, named by its player media id
            // ("ytm:<video id>"), as ConnectSession names what the phone plays.
            val phoneId = OnlineSongs.keyOf(song.uri) ?: song.id.toString()
            MirrorItem(
                // A computer's song as that computer named it; the phone's own by device and id.
                MediaRef(
                    contentKey = remote ?: "dev:$device:$phoneId",
                    home = remote?.let(RemoteSongs::homeOf) ?: device,
                    localId = remote?.let(RemoteSongs::localIdOf) ?: phoneId,
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    durationMs = song.durationMs,
                ),
                origin,
                priority = queued,
                pinned = info?.pinned == true,
                entry = info?.entryId,
            )
        }
    }

    private companion object {
        const val TAG = "HarmonyQueue"
        /** Gathers a burst of changes (a drag, Smart Shuffle appending) into one look. */
        const val MIRROR_DELAY_MS = 300L
        /** How long the player may take to show the computer's edits before the mirror looks anyway. */
        const val EDIT_WAIT_MS = 1_500L
    }
}
