package com.harmony.feature.downloads.queue

import com.harmony.feature.downloads.DownloadSource
import com.harmony.feature.downloads.HarmonyDownloadException
import com.harmony.feature.downloads.SoulseekException
import com.harmony.feature.downloads.SoulseekQueuedException
import com.harmony.feature.downloads.SpotiFlacException
import com.harmony.feature.downloads.SpotiFlacOutputFormat
import com.harmony.feature.downloads.SpotiFlacStage
import com.harmony.feature.downloads.SpotiFlacTransferProgress
import com.harmony.feature.downloads.SpotiFlacVerificationChallenge
import com.harmony.feature.downloads.queue.DownloadReason.Problem
import com.harmony.feature.downloads.queue.DownloadReason.Quality
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadReasonsTest {
    private val now = 1_000_000L
    private fun spoti(type: String?, message: String = "x", provider: String? = "tidal-web") =
        SpotiFlacException(message, errorType = type, provider = provider)
    private fun reason(t: Throwable, source: DownloadSource = DownloadSource.SPOTIFLAC, soulseek: Boolean = false) =
        DownloadReasons.fromFailure(t, source, now, triedSoulseek = soulseek)

    @Test fun `a check waits for the listener, with the page to open`() {
        val challenge = SpotiFlacVerificationChallenge("qobuz", pending = true, verificationUrl = "https://check")
        val r = reason(SpotiFlacException("x", "verification_required", provider = null, verificationChallenge = challenge))
        assertEquals(DownloadReason.NeedsCheck("qobuz", "https://check"), r)
        assertFalse(r.continuesOnItsOwn)
        assertFalse(r.finished)
    }

    @Test fun `a rate limit is a wait with a time, not a failure`() {
        val r = reason(spoti("rate_limit"))
        assertEquals(DownloadReason.Slowed("tidal-web", now + DownloadReasons.DEFAULT_SLOW_DOWN_MS), r)
        assertTrue(r.continuesOnItsOwn)
        // Untyped, by the message, as the runtime maps it.
        assertTrue(reason(spoti(null, "HTTP 429 Too Many Requests")) is DownloadReason.Slowed)
        val later = SpotiFlacException("Server busy", "network", provider = "qobuz-web", retryAfterMs = 45_000)
        assertEquals(DownloadReason.Slowed("qobuz-web", now + 45_000), reason(later))
    }

    @Test fun `no network waits for the network`() {
        assertEquals(DownloadReason.Offline, reason(spoti("network_unavailable")))
        assertEquals(DownloadReason.Offline, reason(IOException("wrapped", UnknownHostException("api"))))
        assertEquals(DownloadReason.Offline, reason(IOException("connect failed: Network is unreachable")))
    }

    @Test fun `a timeout is a timeout even when the network was involved`() {
        assertEquals(Problem.TIMEOUT, (reason(spoti("provider_timeout")) as DownloadReason.Failed).problem)
        val wrapped = IOException("x", SocketTimeoutException("read timed out"))
        assertFalse(reason(wrapped) is DownloadReason.Offline)
    }

    @Test fun `not found offers Soulseek, then YouTube once Soulseek had no copy`() {
        assertEquals(Problem.NOT_FOUND, (reason(spoti("not_found")) as DownloadReason.Failed).problem)
        assertEquals(Problem.NOTHING_ANYWHERE, (reason(spoti("not_found"), soulseek = true) as DownloadReason.Failed).problem)
    }

    @Test fun `a damaged file is retried once by itself`() {
        val r = reason(spoti("integrity_failed"))
        assertEquals(Problem.INTEGRITY, (r as DownloadReason.Failed).problem)
        assertTrue(DownloadReasons.retriesOnce(r))
        assertFalse(DownloadReasons.retriesOnce(reason(spoti("not_found"))))
    }

    @Test fun `a full phone and a lost folder, whatever wrapped them`() {
        assertEquals(Problem.DISK_FULL, (reason(IOException("write failed: ENOSPC (No space left on device)")) as DownloadReason.Failed).problem)
        assertEquals(Problem.FOLDER_LOST, (reason(IOException("publish", SecurityException("no grant"))) as DownloadReason.Failed).problem)
        assertEquals(
            Problem.FOLDER_LOST,
            (reason(FileNotFoundException("content://com.android.externalstorage.documents/tree/x")) as DownloadReason.Failed).problem,
        )
    }

    @Test fun `Soulseek problems`() {
        fun problem(t: Throwable) = (reason(t, DownloadSource.SOULSEEK) as DownloadReason.Failed).problem
        assertEquals(Problem.SOULSEEK_NO_RESULTS, problem(SoulseekException("No matching FLAC source was found.")))
        assertEquals(Problem.SOULSEEK_UNREACHABLE, problem(SoulseekException("No reachable Soulseek source was found.")))
        assertEquals(Problem.SOULSEEK_NOT_CONNECTED, problem(IllegalStateException("Soulseek disconnected before this track could start.")))
        assertEquals(Problem.SOULSEEK_UNREACHABLE, problem(SoulseekQueuedException("ann", 4, "queued")))
    }

    @Test fun `the converter's own failures`() {
        val r = reason(HarmonyDownloadException("YouTube didn't let Harmony read this video.", "yt-dlp: 403"), DownloadSource.YTCONVERTER)
        assertEquals(DownloadReason.Failed(Problem.YOUTUBE, "yt-dlp: 403"), r)
        assertEquals(Problem.YOUTUBE, (reason(RuntimeException("boom"), DownloadSource.YTCONVERTER) as DownloadReason.Failed).problem)
        assertEquals(Problem.OTHER, (reason(RuntimeException("boom")) as DownloadReason.Failed).problem)
    }

    @Test fun `Hi-Res asked, CD came, added with the quiet note`() {
        assertEquals(
            DownloadReason.AddedLower(Quality.CD, Quality.HI_RES),
            DownloadReasons.fromResult(SpotiFlacOutputFormat.FLAC_HI_RES_96, lossless = true, bitDepth = 16, sampleRateHz = 44_100),
        )
        assertEquals(DownloadReason.Added, DownloadReasons.fromResult(SpotiFlacOutputFormat.FLAC_HI_RES_96, true, 24, 96_000))
        assertEquals(DownloadReason.Added, DownloadReasons.fromResult(SpotiFlacOutputFormat.FLAC_HI_RES_96, true, 16, 96_000))
        assertEquals(DownloadReason.Added, DownloadReasons.fromResult(SpotiFlacOutputFormat.FLAC_LOSSLESS, true, 16, 44_100))
        assertEquals(DownloadReason.Added, DownloadReasons.fromResult(SpotiFlacOutputFormat.FLAC_LOSSLESS, true, null, null))
    }

    @Test fun `lossy never passes as lossless`() {
        assertEquals(DownloadReason.OnlyLossy(320), DownloadReasons.fromResult(SpotiFlacOutputFormat.FLAC_LOSSLESS, false, null, 44_100, 320))
        // MP3 asked for is what was wanted.
        assertEquals(DownloadReason.Added, DownloadReasons.fromResult(SpotiFlacOutputFormat.MP3_320, false, null, 44_100, 320))
    }

    @Test fun `finding until bytes move`() {
        assertEquals(DownloadReason.Finding, DownloadReasons.fromProgress(SpotiFlacTransferProgress(SpotiFlacStage.RESOLVING)))
        assertEquals(DownloadReason.Running(0.34f), DownloadReasons.fromProgress(SpotiFlacTransferProgress(SpotiFlacStage.DOWNLOADING, fraction = 0.34f)))
        assertEquals(34, DownloadReason.Running(0.345f).percent)
        assertEquals(null, DownloadReason.Running(null).percent)
    }

    @Test fun `tones follow 06 section 8`() {
        assertEquals(DownloadTone.MUTED, DownloadReason.Queued.tone)
        assertEquals(DownloadTone.AMBER, DownloadReason.GroupRunning(4, 9).tone)
        assertEquals(DownloadTone.SLATE, DownloadReason.WaitingForWifi.tone)
        assertEquals(DownloadTone.MOSS, DownloadReason.Owned.tone)
        assertEquals(DownloadTone.WINE, DownloadReason.Partial(8, 9).tone)
        assertTrue(DownloadReason.Partial(8, 9).finished)
    }
}
