package com.harmony.feature.downloads.queue

import android.net.Uri
import com.harmony.core.database.dao.DownloadRecordDao
import com.harmony.core.database.entity.DownloadRecordEntity
import com.harmony.domain.analysis.model.SpectralReport
import com.harmony.feature.downloads.ConvertedFlac
import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.HarmonyDownloadException
import com.harmony.feature.downloads.IdentifiedTrack
import com.harmony.feature.downloads.SoulseekDownloadPatience
import com.harmony.feature.downloads.SoulseekDownloadedFile
import com.harmony.feature.downloads.SoulseekException
import com.harmony.feature.downloads.SoulseekFormatPreference
import com.harmony.feature.downloads.SoulseekQueuedException
import com.harmony.feature.downloads.SoulseekSearchCandidate
import com.harmony.feature.downloads.SpotiFlacDownloadedFile
import com.harmony.feature.downloads.SpotiFlacException
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacRequestOwner
import com.harmony.feature.downloads.SpotiFlacStage
import com.harmony.feature.downloads.SpotiFlacTransferProgress
import com.harmony.feature.downloads.StagedAudioInfo
import com.harmony.feature.downloads.ValidatedFlac
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** SongDownloader against a fake engine: the same calls, in the same order, as the screens made. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SongDownloaderTest {
    private val dir: File = Files.createTempDirectory("songdl").toFile()

    @After fun clean() { dir.deleteRecursively() }

    private class Records : DownloadRecordDao {
        val rows = mutableListOf<DownloadRecordEntity>()
        override suspend fun upsert(record: DownloadRecordEntity) { rows += record }
        override fun observeRecent(limit: Int): Flow<List<DownloadRecordEntity>> = emptyFlow()
        override suspend fun findByUri(uri: String) = rows.firstOrNull { it.uri == uri }
    }

    private inner class Engines : SongEngines {
        val calls = mutableListOf<String>()
        var spotiResult: () -> SpotiFlacDownloadedFile = { error("no SpotiFLAC result set") }
        var badFiles = setOf<String>()
        /** Peer → what asking it does: null sends a file. */
        var peers = mapOf<String, (SoulseekDownloadPatience) -> Throwable?>()
        var raceWinner: String? = null
        var connected = true

        override suspend fun spotiFlac(
            track: IdentifiedTrack, format: SpotiFlacOutputFormat, owner: SpotiFlacRequestOwner,
            onProgress: (SpotiFlacTransferProgress) -> Unit,
        ): SpotiFlacDownloadedFile {
            calls += "spotiflac:${track.title}:$format:$owner"
            onProgress(SpotiFlacTransferProgress(SpotiFlacStage.DOWNLOADING, fraction = 0.5f))
            return spotiResult()
        }

        override suspend fun atmos(track: IdentifiedTrack, owner: SpotiFlacRequestOwner, onProgress: (SpotiFlacTransferProgress) -> Unit) =
            SongDownloader.Saved("content://atmos/1", "a.m4a", 9, DownloadSource.SPOTIFLAC, "tidal-web", "Dolby Atmos (E-AC-3 JOC)",
                lossless = false, sampleRateHz = 48_000, atmosChannels = 12).also { calls += "atmos" }

        override fun soulseekConnected() = connected
        override suspend fun soulseekSearch(query: String, preference: SoulseekFormatPreference) =
            listOf(peer("ann")).also { calls += "search:$query:$preference" }

        override suspend fun soulseekRace(candidates: List<SoulseekSearchCandidate>, maxPeers: Int): SoulseekSearchCandidate? {
            calls += "race:" + candidates.joinToString(",") { it.username }
            return candidates.firstOrNull { it.username == raceWinner }
        }

        override suspend fun soulseekDownload(candidate: SoulseekSearchCandidate, patience: SoulseekDownloadPatience): SoulseekDownloadedFile {
            calls += "ask:${candidate.username}:$patience"
            peers[candidate.username]?.invoke(patience)?.let { throw it }
            val file = File(dir, "${candidate.username}.${candidate.extension}").apply { writeText("audio") }
            return SoulseekDownloadedFile(file, "${candidate.username} - song.${candidate.extension}", 5)
        }

        override suspend fun youTube(url: String, baseName: String, onProgress: (Float, String) -> Unit): ConvertedFlac {
            calls += "youtube:$url:$baseName"
            onProgress(50f, "[download] 50%")
            return ConvertedFlac(Uri.parse("content://yt/1"), "$baseName.flac", 1234)
        }

        override suspend fun validateFlacUrl(url: String) = ValidatedFlac("$url?final", "Remote Name.flac", "audio/flac").also { calls += "checkLink" }

        override suspend fun directFlac(url: String, baseName: String, onProgress: (Float, String) -> Unit): ConvertedFlac {
            calls += "direct:$url:$baseName"
            return ConvertedFlac(Uri.parse("content://direct/1"), "$baseName.flac", 77)
        }

        override suspend fun validateFlac(file: File): StagedAudioInfo {
            calls += "validateFlac:${file.name}"
            if (file.name in badFiles) throw HarmonyDownloadException("not a FLAC")
            return StagedAudioInfo("flac", 24, 96_000, 200_000)
        }

        override suspend fun validateMp3(file: File): StagedAudioInfo {
            calls += "validateMp3:${file.name}"
            return StagedAudioInfo("mp3", null, 44_100, 200_000)
        }

        override suspend fun checkIdentity(file: File, expected: IdentifiedTrack, durationMs: Long) {
            calls += "identity:${expected.title}:$durationMs"
        }

        override suspend fun publishFlac(file: File, suggestedName: String): ConvertedFlac {
            calls += "publishFlac:$suggestedName"
            file.delete()
            return ConvertedFlac(Uri.parse("content://saved/${suggestedName.hashCode()}"), suggestedName, 42)
        }

        override suspend fun publishMp3(file: File, suggestedName: String): ConvertedFlac {
            calls += "publishMp3:$suggestedName"
            file.delete()
            return ConvertedFlac(Uri.parse("content://saved/${suggestedName.hashCode()}"), suggestedName, 21)
        }
    }

    private val records = Records()
    private val engines = Engines()
    private var rescans = 0
    private var inspectorFails = false
    private val recorder = DownloadRecorder(
        records = records,
        rescan = { rescans++ },
        inspector = { uri, name, size ->
            if (inspectorFails) throw IllegalStateException("decoder missing")
            report(name, size)
        },
        // Unconfined: a LATER scan has run by the time record returns, so the test can count it.
        background = CoroutineScope(Dispatchers.Unconfined),
        clock = { 1_700_000_000_000L },
    )
    private val songs = SongDownloader(engines, recorder)

    private val track = IdentifiedTrack(artist = "Miles Davis", title = "So What", sourceTitle = "Miles Davis - So What", isrc = "USSM15900113")

    private fun spotiFile(format: SpotiFlacOutputFormat = SpotiFlacOutputFormat.FLAC_HI_RES_96): SpotiFlacDownloadedFile {
        val job = File(dir, "job").apply { mkdirs() }
        val file = File(job, "So What.${format.extension}").apply { writeText("audio") }
        return SpotiFlacDownloadedFile(file, "Miles Davis - So What.${format.extension}", "qobuz", format,
            bitrateKbps = if (format == SpotiFlacOutputFormat.MP3_320) 320 else null,
            bitDepth = if (format.isLosslessOutput) 16 else null, sampleRateHz = 44_100, codec = null,
            isrc = "ENGINEISRC", originalTrackId = "deezer:1")
    }

    private fun peer(user: String, ext: String = "flac", score: Int = 90, free: Boolean = true, speed: Long = 1_000) =
        SoulseekSearchCandidate(id = "$user/$ext", username = user, filename = "Music\\$user\\So What.$ext", sizeBytes = 5,
            extension = ext, sampleRate = if (ext == "flac") 44_100 else null, bitDepth = if (ext == "flac") 16 else null,
            bitrateKbps = if (ext == "mp3") 320 else null, freeUploadSlot = free, averageSpeedBytesPerSecond = speed,
            queueLength = 0, score = score, recommendation = "")

    private fun report(name: String, size: Long) = SpectralReport(name, "audio/flac", 44_100, 2, 16, 900, 1, size, true,
        FloatArray(4), 21_000, 30f, SpectralReport.Verdict.GENUINE_LOSSLESS, "")

    @Test fun `SpotiFLAC downloads, checks, saves and records, in that order`() = runBlocking {
        engines.spotiResult = { spotiFile() }
        val steps = mutableListOf<SongDownloader.Step>()
        val saved = songs.spotiFlac(track, SpotiFlacOutputFormat.FLAC_HI_RES_96, inspect = true) { steps += it }

        assertEquals(
            listOf(
                "spotiflac:So What:FLAC_HI_RES_96:DOWNLOADS",
                "validateFlac:So What.flac",
                "identity:So What:200000",
                "publishFlac:Miles Davis - So What.flac",
            ),
            engines.calls,
        )
        assertEquals(
            listOf("Engine", "Validating", "Importing", "Inspecting"),
            steps.map { it::class.simpleName },
        )
        assertEquals(DownloadSource.SPOTIFLAC, saved.source)
        assertEquals("qobuz", saved.provider)
        assertEquals(16, saved.bitDepth)
        assertEquals(44_100, saved.sampleRateHz)
        assertTrue(saved.lossless)
        assertEquals(SpectralReport.Verdict.GENUINE_LOSSLESS, saved.report?.verdict)

        val row = records.rows.single()
        assertEquals("So What", row.title)
        assertEquals("Miles Davis", row.artist)
        assertEquals("SPOTIFLAC", row.source)
        assertEquals("FLAC", row.format)
        // The engine's ids, as Get music recorded them.
        assertEquals("ENGINEISRC", row.isrc)
        assertEquals("deezer:1", row.originalTrackId)
        assertEquals(1_700_000_000_000L, row.downloadedAt)
        assertEquals(1, rescans)
        // The job's staging folder is gone once the song is saved.
        assertFalse(File(dir, "job").exists())
    }

    @Test fun `the Spotify import skips the identity check, waits for the scan and falls back to its own ids`() = runBlocking {
        engines.spotiResult = { spotiFile(SpotiFlacOutputFormat.MP3_320).copy(isrc = null, originalTrackId = null) }
        val record = SongDownloader.RecordAs("So What", "Miles Davis, John Coltrane", originalTrackId = "spotify:abc", isrc = "SPOTIFYISRC")
        var rescanned = false
        val waiting = SongDownloader(engines, DownloadRecorder(records, { rescanned = true }, { _, n, s -> report(n, s) },
            CoroutineScope(Dispatchers.Unconfined), { 1L }))

        val saved = waiting.spotiFlac(
            track, SpotiFlacOutputFormat.MP3_320, SpotiFlacRequestOwner.PLAYLIST_TRANSFER, record,
            checkIdentity = false, scan = DownloadRecorder.Scan.NOW,
        )

        assertTrue(rescanned)
        assertFalse(engines.calls.any { it.startsWith("identity") })
        assertTrue("validateMp3:So What.mp3" in engines.calls)
        assertTrue(engines.calls.last().startsWith("publishMp3"))
        assertFalse(saved.lossless)
        assertNull(saved.bitDepth)
        assertNull(saved.report)
        val row = records.rows.single()
        assertEquals("MP3 320 kbps", row.format)
        assertEquals("spotify:abc", row.originalTrackId)
        assertEquals("SPOTIFYISRC", row.isrc)
        assertEquals("Miles Davis, John Coltrane", row.artist)
    }

    @Test fun `a failed SpotiFLAC download records nothing and throws the engine's error`() = runBlocking {
        val failure = SpotiFlacException("not found", "not_found")
        engines.spotiResult = { throw failure }
        try {
            songs.spotiFlac(track, SpotiFlacOutputFormat.FLAC_LOSSLESS)
            fail("expected the engine's error")
        } catch (e: SpotiFlacException) {
            assertSame(failure, e)
        }
        assertTrue(records.rows.isEmpty())
        assertEquals(0, rescans)
    }

    @Test fun `a file that fails its checks is not saved, and its staging folder goes`() = runBlocking {
        engines.spotiResult = { spotiFile() }
        engines.badFiles = setOf("So What.flac")
        try {
            songs.spotiFlac(track, SpotiFlacOutputFormat.FLAC_HI_RES_96)
            fail("expected the validation error")
        } catch (_: HarmonyDownloadException) { }
        assertFalse(engines.calls.any { it.startsWith("publish") })
        assertTrue(records.rows.isEmpty())
        assertFalse(File(dir, "job").exists())
    }

    @Test fun `Atmos keeps the track's ISRC and the codec as its format`() = runBlocking {
        val saved = songs.atmos(track)
        assertEquals(12, saved.atmosChannels)
        val row = records.rows.single()
        assertEquals("Dolby Atmos (E-AC-3 JOC)", row.format)
        assertEquals("USSM15900113", row.isrc)
        assertEquals(48_000, row.sampleRateHz)
    }

    @Test fun `Soulseek asks the tapped peer first, then the race winner, then the rest`() = runBlocking {
        val tapped = peer("cy", speed = 1)
        val results = listOf(peer("ann", speed = 9), peer("bob", speed = 5), tapped, peer("dan", speed = 3))
        engines.raceWinner = "bob"
        engines.peers = mapOf(
            "cy" to { _ -> SoulseekException("denied") },
            "bob" to { _ -> SoulseekException("denied") },
        )
        val steps = mutableListOf<SongDownloader.Step>()
        val saved = songs.soulseek(results, chosen = tapped) { steps += it }

        assertEquals("race:cy,ann,bob", engines.calls.first())
        assertEquals(
            listOf("ask:cy:FAST", "ask:bob:FAST", "ask:ann:FAST"),
            engines.calls.filter { it.startsWith("ask") },
        )
        assertEquals("ann", saved.soulseekUsername)
        assertEquals(2, steps.count { it is SongDownloader.Step.PeerFailed })
        assertTrue(steps.first() is SongDownloader.Step.PreparingPeers)
        // A peer's file has no known title: the file's name stands in.
        assertEquals("So What", records.rows.single().title)
        assertEquals("FLAC", records.rows.single().format)
    }

    @Test fun `an MP3 from a peer is checked and saved as an MP3`() = runBlocking {
        val saved = songs.soulseek(listOf(peer("ann", ext = "mp3")))
        assertTrue("validateMp3:ann.mp3" in engines.calls)
        assertTrue(engines.calls.any { it.startsWith("publishMp3:ann - song.mp3") })
        assertFalse(saved.lossless)
        assertEquals("MP3", records.rows.single().format)
    }

    @Test fun `a broken file counts as that peer failing`() = runBlocking {
        engines.badFiles = setOf("ann.flac")
        val saved = songs.soulseek(listOf(peer("ann", speed = 9), peer("bob", speed = 1)))
        assertEquals("bob", saved.soulseekUsername)
        assertFalse(File(dir, "ann.flac").exists())
    }

    @Test fun `when everyone is busy, wait in the shallowest queue, then ask once more`() = runBlocking {
        var patientAsked = false
        engines.peers = mapOf(
            "ann" to { _ -> SoulseekQueuedException("ann", 7, "queued") },
            "bob" to { patience ->
                if (patience == SoulseekDownloadPatience.PATIENT) { patientAsked = true; SoulseekQueuedException("bob", 1, "still queued") }
                else if (!patientAsked) SoulseekQueuedException("bob", 2, "queued") else null
            },
            "cy" to { _ -> SoulseekException("offline") },
        )
        val steps = mutableListOf<SongDownloader.Step>()
        val saved = songs.soulseek(listOf(peer("ann", speed = 9), peer("bob", speed = 5), peer("cy", speed = 1))) { steps += it }

        assertEquals("bob", saved.soulseekUsername)
        assertEquals(
            listOf("ask:ann:FAST", "ask:bob:FAST", "ask:cy:FAST", "ask:bob:PATIENT", "ask:bob:FAST"),
            engines.calls.filter { it.startsWith("ask") },
        )
        val waits = steps.filterIsInstance<SongDownloader.Step.WaitingForPeer>()
        assertEquals(listOf(false, true), waits.map { it.again })
        assertEquals(2, waits.first().place)
    }

    @Test fun `nobody sends it, the last peer's error and nothing recorded`() = runBlocking {
        engines.peers = mapOf("ann" to { _ -> SoulseekException("offline") })
        try {
            songs.soulseek(listOf(peer("ann")))
            fail("expected a failure")
        } catch (e: SoulseekException) {
            assertEquals("offline", e.message)
        }
        assertTrue(records.rows.isEmpty())
    }

    @Test fun `no candidates at all says so`() = runBlocking {
        try {
            songs.soulseek(emptyList())
            fail("expected a failure")
        } catch (e: SoulseekException) {
            assertEquals("No reachable Soulseek source was found.", e.message)
        }
    }

    @Test fun `Soulseek search needs the connection`() = runBlocking {
        assertEquals(1, songs.findOnSoulseek("So What", SoulseekFormatPreference.FLAC_ONLY).size)
        engines.connected = false
        try {
            songs.findOnSoulseek("So What", SoulseekFormatPreference.FLAC_ONLY)
            fail("expected a failure")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Soulseek disconnected"))
        }
    }

    @Test fun `YouTube is recorded after the check, with what the check found`() = runBlocking {
        val steps = mutableListOf<SongDownloader.Step>()
        val saved = songs.youTube("https://youtu.be/x", "Miles Davis - So What", SongDownloader.RecordAs("So What", "Miles Davis")) { steps += it }
        assertEquals(listOf("Converting", "Inspecting"), steps.map { it::class.simpleName })
        assertNotNull(saved.report)
        val row = records.rows.single()
        assertEquals("YTCONVERTER", row.source)
        assertEquals("FLAC", row.format)
        assertEquals(16, row.bitDepth)
        assertEquals(44_100, row.sampleRateHz)
        assertFalse(saved.lossless)
    }

    @Test fun `YouTube without a title takes the file's name, and a failed check still records it`() = runBlocking {
        inspectorFails = true
        val saved = songs.youTube("https://youtu.be/x", "Harmony download", SongDownloader.RecordAs("", ""))
        assertTrue(saved.inspectionFailure is IllegalStateException)
        assertEquals("Harmony download", records.rows.single().title)
        assertNull(records.rows.single().bitDepth)
    }

    @Test fun `a direct link uses the server's name and is not written to the history`() = runBlocking {
        val steps = mutableListOf<SongDownloader.Step>()
        val saved = songs.directFlac("https://example.org/a.flac", "Fallback", inspect = true) { steps += it }
        assertEquals(listOf("checkLink", "direct:https://example.org/a.flac?final:Remote Name"), engines.calls)
        assertEquals(listOf("LinkChecked", "Inspecting"), steps.map { it::class.simpleName })
        assertNull(saved.source)
        assertTrue(records.rows.isEmpty())
    }

    private fun assertNotNull(value: Any?) = org.junit.Assert.assertNotNull(value)
}
