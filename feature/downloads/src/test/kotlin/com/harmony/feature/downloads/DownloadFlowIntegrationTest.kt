@file:Suppress("DEPRECATION")

package com.harmony.feature.downloads

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.PlayerState
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.OnlineMixFeed
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.PlaybackController
import com.harmony.feature.downloads.queue.DownloadJob
import com.harmony.feature.downloads.queue.DownloadJobState
import com.harmony.feature.downloads.queue.GetMusicRequests
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.util.ReflectionHelpers

/** Replays provider replies at the native boundary. No credentials or external requests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadFlowIntegrationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var engine: SpotiFlacDownloadEngine
    private lateinit var repository: MusicDownloadRepository
    private val samples = TestFlac.pcm(44_100, 17)
    private val track = CatalogTrack("vid00000001", "Harbour", listOf("Mira Sol"), null, null, 1000, CatalogKind.SONG, null, true)
    private val requests = mutableListOf<JSONObject>()
    private var searches = 0
    private var checks = 0
    private var deliver = true
    /** What Tidal answers; by default the busy timeout every test before this one expected. */
    private var tidalReply: (JSONObject) -> String = {
        """{"success":false,"error_type":"network","error":"HTTP request timeout exceeded; Server busy, retry shortly"}"""
    }

    private var qobuzReply: (JSONObject) -> String = {
        """{"success":false,"error_type":"runtime_error","error":"HTTP 404: Upstream request failed"}"""
    }

    private fun delivered(request: JSONObject, service: String, bytes: ByteArray = TestFlac.encode(samples)): String {
        val file = File(request.getString("output_dir"), "song.flac")
        file.writeBytes(bytes)
        return JSONObject().put("success", true).put("service", service).put("file_path", file.path).toString()
    }
    private var authReply: () -> String = {
        """{"extension_id":"amazon","auth_url":"https://example.org/verify","callback_url":"mornye://callback"}"""
    }

    private val backend = object : SpotiFlacBackend by createSpotiFlacBackend() {
        override fun resetDownloadCancel(itemId: String) = Unit
        override fun cancelDownload(itemId: String) = Unit
        override fun clearItemProgress(itemId: String) = Unit
        override fun getAllDownloadProgress() = "{}"
        override fun pendingAuthJson(extensionId: String): String {
            checks++
            return authReply()
        }
        override fun searchTracksWithMetadataProviders(query: String, limit: Long, includeExtensions: Boolean): String {
            searches++
            return """[{"id":"search-id","qobuz_id":"42","provider_id":"qobuz-web","name":"Harbour","artists":"Mira Sol","duration_ms":1000,"isrc":"FRABC2500001"}]"""
        }
        override fun downloadByStrategy(requestJson: String): String {
            val request = JSONObject(requestJson)
            requests.add(request)
            return when (request.getString("service")) {
                "tidal-web" -> tidalReply(request)
                "qobuz-web" -> qobuzReply(request)
                "deezer" -> {
                    if (!deliver) return """{"success":false,"error_type":"song_not_found"}"""
                    val file = File(request.getString("output_dir"), "song.flac")
                    file.writeBytes(TestFlac.encode(samples))
                    JSONObject().put("success", true).put("service", "deezer").put("file_path", file.path).toString()
                }
                "amazon" -> """{"success":false,"error_type":"verification_required"}"""
                else -> error("No route")
            }
        }
    }

    private fun connected(type: Int) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)!!
        shadowOf(connectivity).setActiveNetworkInfo(
            ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, type, 0, true, true),
        )
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork!!, capabilities)
    }

    @Before fun setUp() {
        connected(ConnectivityManager.TYPE_WIFI)
        ShadowStatFs.registerStats(context.cacheDir, 2_000_000, 1_000_000, 1_000_000)
        engine = SpotiFlacDownloadEngine(context)
        // Only replace startup and native I/O. Run the actual route, validation,
        // metadata, verification, staging, and cache code in the Android environment.
        ReflectionHelpers.setField(engine, "backend", backend)
        ReflectionHelpers.setField(engine, "initialized", true)
        ReflectionHelpers.setField(engine, "providerQualityOptions", mapOf("deezer" to listOf(SpotiFlacQualityOption("flac"))))
        engine.setParallelDownloadsEnabled(false)
        repository = MusicDownloadRepository(context) { engine }
    }

    private fun mix(lossless: Boolean = true): OnlineMixPreparer {
        val player = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PlaybackController::class.java)) { _, method, _ ->
            check(method.name == "getPlayerState")
            MutableStateFlow(PlayerState())
        } as PlaybackController
        return OnlineMixPreparer(context, { engine }, { repository }, SettingsRepository(context).also { runBlocking { it.setOnlineMixEngine(lossless, python = false) } }, player, { OnlineMixFeed.NONE })
    }

    /** File-backed Android destination. Records when a new song is made visible. */
    private class MusicStore(val file: File) : ContentProvider() {
        val saved = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "7")
        val pending = mutableListOf<Int>()
        var refusePublish = false
        var removed = false
        override fun onCreate() = true
        override fun getType(uri: Uri) = "audio/flac"
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            assertEquals(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, uri)
            assertEquals("audio/flac", values!!.getAsString(MediaStore.Audio.Media.MIME_TYPE))
            assertTrue(values.getAsString(MediaStore.Audio.Media.DISPLAY_NAME).endsWith(".flac"))
            pending += values.getAsInteger(MediaStore.Audio.Media.IS_PENDING)
            return saved
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            assertEquals(saved, uri)
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
            assertEquals(saved, uri)
            assertTrue(file.length() > 0)
            if (refusePublish) return 0
            pending += values!!.getAsInteger(MediaStore.Audio.Media.IS_PENDING)
            return 1
        }
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
            assertEquals(saved, uri)
            removed = true
            return if (file.delete()) 1 else 0
        }
    }

    private fun musicStore(): MusicStore = MusicStore(File(context.filesDir, "library.flac")).apply {
        attachInfo(context, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, this)
    }

    @Test fun selectedSongSurvivesQueueAndUsesTheWorkingLosslessSource() = runBlocking {
        val hit = repository.searchSpotiFlacTracks("Mira Sol Harbour").single()
        val selected = repository.resolveSpotiFlacTrack(hit)
        val request = GetMusicRequests.lossless(selected, SpotiFlacOutputFormat.FLAC_LOSSLESS)
        val job = DownloadJob.of(request.entity(DownloadJobState.QUEUED, 1))
        val result = engine.download(job.track, job.format!!) {}
        assertEquals(listOf("tidal-web", "qobuz-web", "deezer"), requests.map { it.getString("service") })
        assertEquals("42", requests[1].getString("qobuz_id"))
        assertEquals("42", requests[1].getJSONObject("availability").getString("qobuz_id"))
        assertEquals("flac", requests.last().getString("quality"))
        val duration = repository.validateStagedFlac(result.tempFile).durationMs
        assertEquals(1000L, duration)
        repository.validateSpotiFlacIdentity(result.tempFile, job.track, duration)
        val media = musicStore()
        val saved = repository.publishStagedFlac(result.tempFile, result.suggestedFileName)
        assertEquals(media.saved, saved.uri)
        assertEquals(listOf(1, 0), media.pending)
        assertEquals(media.file.length(), saved.sizeBytes)
        assertFalse(result.tempFile.exists())
        assertEquals(null, StagedFlacTags.peek(result.tempFile))
        val bytes = media.file.readBytes()
        assertTrue(bytes.toString(Charsets.ISO_8859_1).contains("Harbour"))
        assertArrayEquals(samples, TestFlac.decode(bytes).samples)
    }

    @Test fun aTidalStreamTimeoutGetsOneMoreTurnBeforeTheSongWaitsForAChecks() = runBlocking {
        // Yesterday's song 29: Tidal ran out of time finding the stream, Qobuz and Deezer had
        // nothing, Amazon wanted a check, and the song waited for it though Tidal's next try worked.
        ReflectionHelpers.setField(engine, "availableProviders", listOf("tidal-web", "qobuz-web", "deezer", "amazon"))
        deliver = false
        var tidalCalls = 0
        tidalReply = { request ->
            if (++tidalCalls == 1) """{"success":false,"error_type":"timeout","error":"stream resolution timeout: extension took too long to resolve an audio stream"}"""
            else delivered(request, "tidal-web")
        }
        val song = IdentifiedTrack("Mira Sol", "Harbour", "Harbour", tidalId = "77", qobuzId = "42")
        val downloaded = engine.download(song, SpotiFlacOutputFormat.FLAC_LOSSLESS) {}
        assertEquals("tidal-web", downloaded.provider)
        assertEquals(listOf("tidal-web", "qobuz-web", "deezer", "amazon", "tidal-web"), requests.map { it.getString("service") })
        assertEquals(2, tidalCalls)
    }

    /** As on a listener's Galaxy S22: Tidal refused the search, Qobuz "ok" with a header that is right and noise after it. */
    private fun qobuzSendsNoise() {
        tidalReply = { """{"success":false,"error_type":"not_found","error":"HTTP 401 for https://tidal.com/v1/search/tracks"}""" }
        qobuzReply = { request -> delivered(request, "qobuz-web", FlacFrameCheckTest.damaged(TestFlac.encode(samples))) }
    }

    @Test fun aDamagedSongIsRefusedAndTheNextSourceIsAsked() = runBlocking {
        qobuzSendsNoise()
        val song = IdentifiedTrack("Mira Sol", "Harbour", "Harbour", qobuzId = "42")
        val downloaded = engine.download(song, SpotiFlacOutputFormat.FLAC_LOSSLESS) {}
        assertEquals("deezer", downloaded.provider)
        assertArrayEquals(samples, TestFlac.decode(downloaded.tempFile.readBytes()).samples)
    }

    @Test fun whenNoOtherSourceHasTheSongItSaysTheFileWasDamaged() = runBlocking {
        qobuzSendsNoise()
        deliver = false
        ReflectionHelpers.setField(engine, "availableProviders", listOf("tidal-web", "qobuz-web", "deezer"))
        val song = IdentifiedTrack("Mira Sol", "Harbour", "Harbour", qobuzId = "42")
        val failure = runCatching { engine.download(song, SpotiFlacOutputFormat.FLAC_LOSSLESS) {} }.exceptionOrNull() as SpotiFlacException
        assertEquals("integrity_failed", failure.errorType)
        assertEquals("qobuz-web", failure.provider)
    }

    @Test fun aDamagedSongLeavesTheOthersCheckToTheListener() = runBlocking {
        qobuzSendsNoise()
        ReflectionHelpers.setField(engine, "availableProviders", listOf("tidal-web", "amazon", "qobuz-web"))
        val song = IdentifiedTrack("Mira Sol", "Harbour", "Harbour", qobuzId = "42")
        val failure = runCatching { engine.download(song, SpotiFlacOutputFormat.FLAC_LOSSLESS) {} }.exceptionOrNull() as SpotiFlacException
        assertEquals("verification_required", failure.errorType)
        assertEquals("amazon", failure.provider)
    }

    @Test fun aDamagedFlacIsNotValidFromAnySource() = runBlocking {
        val file = File(context.cacheDir, "peer.flac").apply { writeBytes(FlacFrameCheckTest.damaged(TestFlac.encode(samples))) }
        assertTrue(runCatching { repository.validateStagedFlac(file) }.exceptionOrNull() is HarmonyDownloadException)
    }

    @Test fun aTidalTimeoutGetsOnlyOneMoreTurn() = runBlocking {
        ReflectionHelpers.setField(engine, "availableProviders", listOf("tidal-web", "deezer"))
        deliver = false
        var tidalCalls = 0
        tidalReply = {
            tidalCalls++
            """{"success":false,"error_type":"timeout","error":"stream resolution timeout"}"""
        }
        val song = IdentifiedTrack("Mira Sol", "Harbour", "Harbour", tidalId = "77")
        assertTrue(runCatching { engine.download(song, SpotiFlacOutputFormat.FLAC_LOSSLESS) {} }.isFailure)
        assertEquals("a slow source must not be asked again and again", 2, tidalCalls)
    }

    @Test fun anUnpublishedSongLeavesNoPartialLibraryEntry() = runBlocking {
        val media = musicStore().apply { refusePublish = true }
        val staged = File(context.cacheDir, "input.flac").apply { writeBytes(TestFlac.encode(samples)) }
        val failure = runCatching { repository.publishStagedFlac(staged, "Harbour") }.exceptionOrNull()
        assertTrue(failure.toString(), failure is IllegalStateException)
        assertEquals(listOf(1), media.pending)
        assertTrue(media.removed)
        assertFalse(media.file.exists())
        assertFalse(staged.exists())
    }

    @Test fun losingConnectivityDoesNotUseAnAttemptOrPreventUsingTheCache() = runBlocking {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)!!
        shadowOf(connectivity).setActiveNetworkInfo(null)
        val preparer = mix()
        assertEquals(PrepareOutcome.Held("no network"), preparer.prepare(track) {})
        assertEquals(0, searches)
        connected(ConnectivityManager.TYPE_WIFI)
        assertTrue(preparer.prepare(track) {} is PrepareOutcome.Ready)
        shadowOf(connectivity).setActiveNetworkInfo(null)
        assertTrue(preparer.prepare(track) {} is PrepareOutcome.Ready)
        assertEquals(1, searches)
    }

    @Test fun aSongDownloadedFromAYouTubeMixIsRealFlac() = runBlocking {
        connected(ConnectivityManager.TYPE_WIFI)
        val outcome = mix(lossless = false).prepareLossless(track)
        assertEquals("FLAC", (outcome as PrepareOutcome.Ready).audio.codec)
    }

    @Test fun aMeteredNetworkDefersBeforeAnySearchAndWifiLetsTheMixStart() = runBlocking {
        connected(ConnectivityManager.TYPE_MOBILE)
        val preparer = mix()
        assertEquals(PrepareOutcome.Held("waiting for Wi-Fi"), preparer.prepare(track) {})
        assertEquals(0, searches)
        assertTrue(requests.isEmpty())
        connected(ConnectivityManager.TYPE_WIFI)
        assertTrue(preparer.prepare(track) {} is PrepareOutcome.Ready)
    }

    @Test fun onlineMixPublishesVerifiedFlacAndReusesItWithoutASecondSearch() = runBlocking {
        val preparer = mix()
        val manual = IdentifiedTrack("Other", "Manual", "Manual", tidalId = "92", qobuzId = "31")
        engine.rememberPendingVerificationTrackFor(manual, SpotiFlacRequestOwner.DOWNLOADS)
        val result = preparer.prepare(track) {}
        assertTrue(result.toString(), result is PrepareOutcome.Ready)
        val target = OnlineSongs.fileFor(context.cacheDir, track.videoId)
        assertEquals(target.path, (result as PrepareOutcome.Ready).audio.path)
        assertArrayEquals(samples, TestFlac.decode(target.readBytes()).samples)
        assertEquals(3, requests.size)
        connected(ConnectivityManager.TYPE_MOBILE)
        assertTrue(preparer.prepare(track) {} is PrepareOutcome.Ready)
        assertEquals(1, searches)
        assertEquals(3, requests.size)
        assertEquals(manual, engine.pendingVerificationTrack())
        assertFalse(target.parentFile!!.list()!!.any { it.endsWith(".part") })
    }

    @Test fun aMixCheckDoesNotReplaceTheManualSongAndABusySourceIsNotHammered() = runBlocking {
        deliver = false
        val manual = IdentifiedTrack("Other", "Manual", "Manual", qobuzId = "31")
        engine.rememberPendingVerificationTrackFor(manual, SpotiFlacRequestOwner.DOWNLOADS)
        val preparer = mix()
        val wait = preparer.prepare(track) {}
        assertTrue(wait.toString(), wait is PrepareOutcome.NotVerified)
        assertFalse((wait as PrepareOutcome.NotVerified).blocksQueue)
        assertEquals("amazon", engine.setAsideVerification.value?.providerId)
        assertEquals(manual, engine.pendingVerificationTrack())
        assertEquals(1, checks)
        deliver = true
        assertTrue(preparer.prepare(track.copy(videoId = "vid00000002")) {} is PrepareOutcome.Ready)
        assertEquals(1, requests.count { it.getString("service") == "tidal-web" })
    }

    @Test fun aFailedSessionCheckNeverCreatesAnActiveKeyOrRepeatsTheCall() = runBlocking {
        authReply = { error("provider offline") }
        assertTrue(runCatching { engine.getVerificationChallenge("amazon") }.isFailure)
        assertFalse(engine.activeKeyExpiries.value.containsKey("amazon"))
        assertEquals(1, checks)
        authReply = { "" }
        assertTrue(engine.getVerificationChallenge("amazon").usable)
        assertEquals(2, checks)
        assertTrue(engine.activeKeyExpiries.value.containsKey("amazon"))
        authReply = { error("connection lost") }
        assertTrue(runCatching { engine.getVerificationChallenge("amazon") }.isFailure)
        assertFalse(engine.activeKeyExpiries.value.containsKey("amazon"))
        assertEquals(3, checks)
    }

    @Test fun aManualCheckCanResolveTheMixPromptWithoutABrowserCallback() = runBlocking {
        ReflectionHelpers.setField(engine, "availableProviders", listOf("amazon"))
        val result = mix().prepare(track) {}
        assertTrue(result.toString(), result is PrepareOutcome.NotVerified && result.blocksQueue)
        assertEquals("amazon", engine.setAsideVerification.value?.providerId)
        assertTrue(engine.verifyAllProviders(forceRefresh = true).single().pending)
        authReply = { "" }
        assertTrue(engine.getVerificationChallenge("amazon").usable)
        assertEquals(null, engine.setAsideVerification.value)
        assertTrue(engine.verifyAllProviders(forceRefresh = false).single().usable)
        assertEquals(3, checks)
    }

    @Test fun aRepeatedCheckWithNoPageDoesNotClaimSuccessOrBlockOtherSongs() = runBlocking {
        ReflectionHelpers.setField(engine, "availableProviders", listOf("qobuz-web", "amazon"))
        authReply = { "" }
        val song = repository.resolveSpotiFlacTrack(repository.searchSpotiFlacTracks("Mira Sol Harbour").single())
        val failure = runCatching { engine.download(song, SpotiFlacOutputFormat.FLAC_LOSSLESS) {} }.exceptionOrNull()
        assertTrue(failure.toString(), failure is SpotiFlacException)
        failure as SpotiFlacException
        assertEquals("verification_required", failure.errorType)
        assertTrue(failure.otherSourceCheckedTrack)
        assertTrue(failure.verificationChallenge?.pending == true)
        assertFalse(engine.activeKeyExpiries.value.containsKey("amazon"))
        assertEquals(2, checks)
        assertEquals(listOf("qobuz-web", "amazon", "amazon"), requests.map { it.getString("service") })
    }
}
