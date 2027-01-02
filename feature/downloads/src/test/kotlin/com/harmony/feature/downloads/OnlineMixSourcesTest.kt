package com.harmony.feature.downloads

import com.harmony.domain.online.CatalogKind
import com.harmony.domain.online.CatalogTrack
import com.harmony.domain.online.PrepareOutcome
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class OnlineMixSourcesTest {
    @Test
    fun busySourcesArePausedIndependentlyAndTheEarliestOneCanResume() {
        var clock = 0L
        val backoff = SpotiFlacSourceBackoff { clock }
        val busy = JSONObject("""{"error_type":"network","error":"HTTP request timeout exceeded; Server busy, retry shortly"}""")
        val limited = JSONObject("""{"error_type":"rate_limit","retry_after_seconds":90}""")
        val missing = JSONObject("""{"error_type":"runtime_error","error":"HTTP 404: Upstream request failed"}""")
        assertTrue(backoff.record("tidal-web", busy))
        clock += 5_000
        assertTrue(backoff.record("deezer", limited))
        assertFalse(backoff.record("qobuz-web", missing))
        assertFalse(backoff.record("amazon", JSONObject("""{"error_type":"verification_required","error":"503"}""")))
        assertEquals(0L, backoff.remainingMs("qobuz-web"))
        assertEquals(0L, backoff.remainingMs("amazon"))
        assertEquals(55_000L, backoff.remainingMs("tidal-web"))
        val delayed = setOf("deezer", "tidal-web")
        val wait = OnlineSourceMatch.outcomeOf(backoff.failure(delayed, checkedTrack = false)!!) as PrepareOutcome.TemporaryError
        assertEquals(55_000L, wait.retryAfterMs)
        assertTrue(wait.blocksQueue)
        val scoped = OnlineSourceMatch.outcomeOf(backoff.failure(delayed, checkedTrack = true)!!) as PrepareOutcome.TemporaryError
        assertFalse(scoped.blocksQueue)
        clock += 55_000
        assertEquals(0L, backoff.remainingMs("tidal-web"))
        assertEquals(35_000L, backoff.remainingMs("deezer"))
        assertNull(backoff.failure(emptySet(), false))
    }

    private val track = CatalogTrack("vid00000001", "Scrisoare din trecut", listOf("Subcarpați"), "Aripi de lumină", null, 241_000, CatalogKind.SONG, null, true)

    private fun listed(title: String, artist: String, ms: Long, isrc: String? = null, score: Int = 90, id: String = title) =
        SpotiFlacSearchCandidate(id, artist, title, "", ms, null, score, source = "Tidal", isrc = isrc)

    @Test
    fun onlyTheSameRecordingIsDownloaded() {
        val chosen = OnlineSourceMatch.pick(track, listOf(
            listed("Scrisoare din trecut (Live)", "Subcarpati", 241_000, id = "live"),
            listed("Scrisoare din trecut", "Subcarpati", 260_000, id = "long"),
            listed("Scrisoare din trecut", "Vama", 241_000, id = "other-artist"),
            listed("Scrisoare Din Trecut", "SUBCARPAŢI", 242_000, id = "right", score = 70),
            listed("Scrisoare din trecut", "Subcarpați", 241_500, isrc = "ROA231800001", id = "right-isrc", score = 60),
        ))
        assertEquals("the ISRC-bearing copy of the same recording first", "right-isrc", chosen?.metadataId)
        assertNull(OnlineSourceMatch.pick(track, listOf(listed("Scrisoare din trecut (Live)", "Subcarpati", 241_000))))
        assertNull(OnlineSourceMatch.pick(track, listOf(listed("Scrisoare din trecut", "Subcarpati", 250_000))))
    }

    @Test
    fun anUnknownLengthIsNotARejection() {
        assertTrue(OnlineSourceMatch.lengthAgrees(240_000, null))
        assertTrue(OnlineSourceMatch.lengthAgrees(null, 240_000))
        assertTrue(OnlineSourceMatch.lengthAgrees(247_900, 240_000))
        assertFalse(OnlineSourceMatch.lengthAgrees(248_100, 240_000))
    }

    @Test
    fun engineFailuresKeepTheirMeaning() {
        fun outcome(type: String?, message: String = "x") = OnlineSourceMatch.outcomeOf(SpotiFlacException(message, errorType = type, provider = "tidal"))
        assertTrue(outcome("verification_required") is PrepareOutcome.NotVerified)
        assertTrue(outcome("not_found") is PrepareOutcome.NotAvailable)
        assertTrue(outcome("unsupported_lossless_quality") is PrepareOutcome.NotAvailable)
        assertTrue(outcome("rate_limit") is PrepareOutcome.TemporaryError)
        assertTrue(outcome(null, "Unable to resolve host") is PrepareOutcome.TemporaryError)
        assertTrue(outcome("integrity_failed") is PrepareOutcome.RejectedAudio)
        assertTrue(outcome("storage_error") is PrepareOutcome.Held)
    }

    @Test
    fun activeMp3AndItsPartialFilesAreProtectedWhenClearing() {
        val dir = Files.createTempDirectory("online-cache-mp3").toFile()
        try {
            val cache = OnlineCache(dir)
            val active = dir.resolve("vid00000001.1234567890abcdef.320.mp3").apply { writeBytes(ByteArray(16)) }
            val part = dir.resolve(active.name + ".part").apply { writeBytes(ByteArray(4)) }
            val tag = dir.resolve(active.name + ".part.etag").apply { writeText("digest") }
            val idle = dir.resolve("vid00000002.1234567890abcdef.256.mp3").apply { writeBytes(ByteArray(16)) }
            assertFalse(cache.makeRoom(OnlineCache.LIMIT_BYTES, setOf("vid00000001")))
            assertFalse(idle.exists())
            assertTrue(active.exists())
            assertEquals(0, cache.clearUnused(setOf("vid00000001")))
            assertTrue(part.exists() && tag.exists())
            assertEquals(3, cache.clearUnused(emptySet()))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun reservationsCountTheWholeTransferOnceAndExpireAbandonedPartialsWithTheirTags() {
        val dir = Files.createTempDirectory("online-cache-reservations").toFile()
        try {
            val cache = OnlineCache(dir)
            val part = dir.resolve("vid00000001.1234567890abcdef.256.mp3.part").apply { writeBytes(ByteArray(20)) }
            val other = dir.resolve("vid00000002.1234567890abcdef.256.mp3.part")
            val old = dir.resolve("vid00000003.1234567890abcdef.320.mp3.part").apply {
                writeBytes(ByteArray(10))
                setLastModified(1_000L)
            }
            val oldTag = dir.resolve(old.name + ".etag").apply { writeText("old") }
            assertTrue(cache.reserve(part, OnlineCache.LIMIT_BYTES - 40, emptySet()))
            assertFalse(old.exists() || oldTag.exists())
            assertFalse(cache.reserve(other, 41, emptySet()))
            assertTrue(cache.reserve(other, 40, emptySet()))
            assertTrue(part.exists())
            cache.release(part)
            cache.release(other)
            assertTrue(cache.makeRoom(OnlineCache.LIMIT_BYTES - 20, setOf("vid00000001")))
            assertFalse(cache.makeRoom(OnlineCache.LIMIT_BYTES - 19, setOf("vid00000001")))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun aFullProtectedCacheRefusesAdmission() {
        val dir = Files.createTempDirectory("online-cache-full").toFile()
        try {
            val queued = dir.resolve("queued00001.flac").apply { writeBytes(ByteArray(10)) }
            val cache = OnlineCache(dir)
            assertFalse(cache.makeRoom(OnlineCache.LIMIT_BYTES - 5, setOf("queued00001")))
            assertTrue("protected audio survives failed admission", queued.exists())
            assertFalse(cache.makeRoom(OnlineCache.LIMIT_BYTES + 1, emptySet()))
            assertTrue(queued.exists())
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun rejectedPublicationKeepsTheStagedFileAndCreatesNoTarget() {
        val dir = Files.createTempDirectory("online-cache-store").toFile()
        val staged = Files.createTempFile("online-staged", ".flac").toFile()
        try {
            staged.writeText("fLaC")
            val oversized = object : java.io.File(staged.path) {
                override fun length(): Long = OnlineCache.LIMIT_BYTES + 1
            }
            val target = dir.resolve("abcdefghijk.flac")
            assertFalse(OnlineCache(dir).store(oversized, target, emptySet()))
            assertTrue(staged.exists())
            assertFalse(target.exists())
            assertFalse(dir.resolve("abcdefghijk.flac.part").exists())
            assertTrue(OnlineCache(dir).store(staged, target, emptySet()))
            assertEquals("fLaC", target.readText())
        } finally {
            staged.delete()
            dir.deleteRecursively()
        }
    }

    @Test
    fun aFailedCacheMoveNeverDeletesAnExistingEntryOrLeavesAPartialFile() {
        val dir = Files.createTempDirectory("online-mix").toFile()
        try {
            val cache = OnlineCache(dir)
            val target = dir.resolve("abcdefghijk.flac").apply { writeText("old") }
            val broken = object : java.io.File(dir, "stage") {
                override fun renameTo(dest: java.io.File) = false
                override fun length() = super.length() + 1
            }.apply { writeText("short copy") }
            assertTrue(runCatching { cache.place(broken, target) }.exceptionOrNull() is java.io.IOException)
            assertEquals("old", target.readText())
            assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun theCacheMakesRoomWithoutTouchingWhatTheQueueHolds() {
        val dir = Files.createTempDirectory("online-mix").toFile()
        try {
            val cache = OnlineCache(dir)
            val now = System.currentTimeMillis()
            // Three files, oldest first; the oldest is in the queue.
            listOf("queued00001", "old00000002", "new00000003").forEachIndexed { i, id ->
                dir.resolve("$id.flac").apply { writeBytes(ByteArray(10)); setLastModified(now - (3 - i) * 60_000L) }
            }
            cache.makeRoom(OnlineCache.LIMIT_BYTES - 15, setOf("queued00001"))
            assertTrue("kept: the queue holds it", dir.resolve("queued00001.flac").exists())
            assertFalse("the least recently used other one went", dir.resolve("old00000002.flac").exists())

            val staged = Files.createTempFile("staged", ".flac").toFile().apply { writeText("fLaC") }
            val target = dir.resolve("abcdefghijk.flac")
            cache.place(staged, target)
            assertEquals("fLaC", target.readText())
            assertFalse(staged.exists())
            assertFalse(dir.resolve("abcdefghijk.flac.part").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `ordinary YouTube stands in only with the same recording`() {
        val track = com.harmony.domain.online.CatalogTrack(
            "aaaaaaaaaaa", "Night Ferry", listOf("Mira Sol"), null, null, 200_000, com.harmony.domain.online.CatalogKind.SONG, null, null,
        )
        fun pick(title: String, channel: String, ms: Long = 201_000, id: String = "bbbbbbbbbbb") =
            OnlineSourceMatch.pickVideo(track, listOf(YouTubeVideo(id, title, channel, ms))) != null
        org.junit.Assert.assertTrue(pick("Mira Sol - Night Ferry (Official Video)", "SomeLabel"))
        org.junit.Assert.assertTrue(pick("Night Ferry", "Mira Sol - Topic"))
        org.junit.Assert.assertFalse(pick("Mira Sol - Night Ferry (Live)", "Mira Sol"))
        org.junit.Assert.assertFalse(pick("Night Ferry", "Juno Park"))
        org.junit.Assert.assertFalse(pick("Night Ferry", "Mira Sol - Topic", ms = 260_000))
        org.junit.Assert.assertFalse(pick("Night Ferry", "Mira Sol - Topic", ms = 0))
        org.junit.Assert.assertFalse(pick("Night Ferry", "Mira Sol - Topic", id = "aaaaaaaaaaa"))
    }
}
