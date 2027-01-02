@file:Suppress("DEPRECATION")

package com.harmony.feature.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import com.harmony.core.common.online.OnlineMixServer
import com.harmony.core.datastore.SettingsRepository
import com.harmony.core.model.MixSource
import com.harmony.core.model.PlayerState
import com.harmony.domain.online.CandidateStage
import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogResult
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.LocalCopies
import com.harmony.domain.online.MixSessionKey
import com.harmony.domain.online.OnlineCatalog
import com.harmony.domain.online.OnlineMixCoordinator
import com.harmony.domain.online.PrepareOutcome
import com.harmony.domain.online.ReadyPick
import com.harmony.domain.online.SeedTrack
import com.harmony.domain.playback.OnlineSongs
import com.harmony.domain.playback.OnlineStreams
import com.harmony.domain.playback.PlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.shadows.ShadowStatFs
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Real TLS, Python, FFmpeg and Android preparation. No remote catalog, media or credentials. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PythonMixIntegrationTest {
    @get:Rule val folder = TemporaryFolder()
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val player = MutableStateFlow(PlayerState())
    private val first = CatalogTrack("aaaaaaaaaaa", "Orizont", listOf("Stefan Test"), null, null, 65_000, CatalogKind.SONG, null, true)
    private val absent = first.copy(videoId = "bbbbbbbbbbb", title = "Missing")
    private val second = first.copy(videoId = "ccccccccccc", title = "Umbre")

    private fun connect(type: Int) {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)!!
        shadowOf(connectivity).setActiveNetworkInfo(
            ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, type, 0, true, true),
        )
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork!!, capabilities)
        ShadowStatFs.registerStats(context.cacheDir, 2_000_000, 1_000_000, 1_000_000)
    }

    private fun python(): Process {
        val script = generateSequence(File(checkNotNull(System.getProperty("user.dir")))) { it.parentFile }
            .map { File(it, "tools/online_mix/android_fixture.py") }.first { it.isFile }
        val executables = System.getenv("HARMONY_MIX_PYTHON")?.let(::listOf) ?: listOf("python3", "python")
        for (exe in executables) {
            try {
                return ProcessBuilder(exe, "-B", script.path, folder.root.path)
                    .redirectError(File(folder.root, "errors")).start()
            } catch (_: IOException) {
                // Android-only CI may not include a Python installation.
            }
        }
        assumeTrue("Set HARMONY_MIX_PYTHON to a Python 3.11+ executable", false)
        error("No Python executable")
    }

    @Test fun recommendationsToTwoConcurrentStreamsAndAnInterruptedTransfer() = runBlocking {
        val process = python()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val reply = CompletableFuture.supplyAsync { process.inputStream.bufferedReader().readLine() }
                .get(45, TimeUnit.SECONDS)
            assumeTrue("Install ffmpeg, ffprobe and openssl to run this integration test", reply != "missing tools")
            val server = reply?.let(OnlineMixServer::parse)
                ?: error("Python did not start. " + File(folder.root, "errors").readText().takeLast(800))
            val controller = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PlaybackController::class.java)) { _, method, _ ->
                check(method.name == "getPlayerState")
                player
            } as PlaybackController
            val settings = SettingsRepository(context)
            lateinit var feed: OnlineMixCoordinator
            val mix = OnlineMixPreparer(
                context, { error("Unexpected FLAC engine") }, { error("Unexpected downloader") },
                settings, controller, { feed },
            )
            var radioCalls = 0
            val catalog = object : OnlineCatalog {
                override suspend fun searchSongs(query: String, limit: Int) = error("Known seed id")
                override suspend fun radio(videoId: String, limit: Int): CatalogResult<List<CatalogTrack>> {
                    check(videoId == first.videoId)
                    radioCalls++
                    return CatalogResult.Ok(listOf(first, absent, second))
                }
            }
            feed = OnlineMixCoordinator(catalog, mix, LocalCopies.NONE, scope, maxExpansions = 0)
            connect(ConnectivityManager.TYPE_WIFI)
            settings.setOnlineMixEnabled(true)
            settings.setOnlineMixEngine(lossless = false, python = true)
            settings.setOnlineMixServer(null)
            settings.setOnlineMixBitrate(320)
            val pair = PrepareOutcome.Held(OnlineMixCoordinator.PAIR_SERVER_DETAIL)
            val choose = PrepareOutcome.Held(OnlineMixCoordinator.CHOOSE_FOLDER_DETAIL)
            assertEquals(choose, mix.start(first) {})
            val code = server.code
            fun wrong(at: Int) = OnlineMixServer.parse(code.replaceRange(at, at + 1, if (code[at] == '0') "1" else "0"))
            settings.setOnlineMixServer(wrong(code.indexOf('/') + 1))
            assertEquals(pair, mix.start(first) {})
            settings.setOnlineMixServer(wrong(code.lastIndex))
            assertEquals(pair, mix.start(first) {})
            settings.setOnlineMixServer(server)
            assertEquals(server, settings.settings.first().onlineMixServer)
            val savedPairing = File(context.noBackupFilesDir, "online_mix_server.preferences_pb")
            assertTrue(savedPairing.readText().contains(server.code))
            val ordinary = File(context.filesDir, "datastore").listFiles().orEmpty().filter { it.isFile }
            assertFalse(ordinary.any { it.readText().contains(server.code) })
            assertFalse(settings.settings.first().toString().contains(server.code))
            val lanServer = OnlineMixServer.parse("192.168.10.2:" + server.code.substringAfter(':'))!!
            settings.setOnlineMixServer(lanServer)
            connect(ConnectivityManager.TYPE_MOBILE)
            assertEquals(PrepareOutcome.Held("waiting for Wi-Fi"), mix.start(first) {})
            settings.setOnlineMixServer(server)
            val connectivity = context.getSystemService(ConnectivityManager::class.java)!!
            shadowOf(connectivity).setActiveNetworkInfo(null)
            assertEquals(null, connectivity.activeNetwork)

            val a = (mix.start(first) {} as PrepareOutcome.Ready).audio
            assertFalse(File(a.path).exists())
            val current = OnlineSongs.song(first.videoId, "file://" + a.path, first.title, first.artist, "", a.durationMs)
            assertEquals(320, current.bitrateKbps)
            player.value = PlayerState(current, listOf(current), 0, isPlaying = true)
            // Mobile is available for catalog requests. Audio downloads still stay on the phone.
            connect(ConnectivityManager.TYPE_MOBILE)
            assertFalse(settings.settings.first().onlineMixOnMobileData)
            settings.setOnlineMixBitrate(256)
            val key = MixSessionKey(current.id, 100, 1)
            feed.start(key, MixSource.ONLINE, SeedTrack(first.title, first.artist, videoId = first.videoId)) { emptySet() }
            val ready = withTimeout(15_000) {
                feed.state.first { state -> state.candidates.any { it.stage == CandidateStage.READY } }
            }
            assertEquals(1, radioCalls)
            assertEquals(CandidateStage.NOT_AVAILABLE, ready.candidates.first { it.videoId == absent.videoId }.stage)
            val b = (feed.take(key, 1).single() as ReadyPick.Prepared).audio
            assertEquals(256, OnlineSongs.mp3Bitrate(b.path))
            assertTrue(OnlineStreams.get(a.path)?.over == false)
            assertTrue(OnlineStreams.get(b.path)?.over == false)
            assertFalse(File(b.path).exists())
            File(folder.root, "release").createNewFile()
            withTimeout(15_000) {
                OnlineStreams.settle(a.path)
                OnlineStreams.settle(b.path)
            }
            assertArrayEquals(File(folder.root, "library/direct.mp3").readBytes(), File(a.path).readBytes())
            val converted = File(folder.root, "state/audio").listFiles()!!.single { it.extension == "mp3" }
            assertArrayEquals(converted.readBytes(), File(b.path).readBytes())
            assertFalse(File(b.path + ".part.etag").exists())
            assertEquals(listOf("320 0 new", "256 0 new", "256 131072 resume"), File(folder.root, "requests").readLines())

            // A crash left a full-length partial file. Correct length alone cannot admit it.
            val another = second.copy(videoId = "ddddddddddd")
            val cached = OnlineSongs.mp3File(context.cacheDir, another.videoId, server.cacheId, 256)
            cached.writeText("a damaged cache entry")
            val part = File(cached.path + ".part")
            val tag = File(part.path + ".etag")
            val bytes = converted.readBytes()
            tag.writeText(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
            part.writeBytes(bytes)
            assertTrue(mix.start(another) {} is PrepareOutcome.RejectedAudio)
            assertFalse(cached.exists() || part.exists() || tag.exists())
            assertEquals(null, OnlineStreams.get(cached.path))

            connect(ConnectivityManager.TYPE_MOBILE)
            assertEquals(b.path, (mix.start(second) {} as PrepareOutcome.Ready).audio.path)
            feed.stop()
            settings.setOnlineMixServer(null)
            assertFalse(savedPairing.exists() && savedPairing.readText().contains(server.code))
            assertEquals(choose, mix.start(first) {})
        } finally {
            scope.cancel()
            process.destroy()
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly().waitFor()
        }
        Unit
    }
}
