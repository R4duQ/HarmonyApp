package com.harmony.desktop.ui

import com.harmony.desktop.library.CoverCache
import com.harmony.desktop.online.OnlineInfo
import com.harmony.desktop.player.Art
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class ImageLoaderAndArtistArtTest {

    private fun samplePngBytes(): ByteArray {
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(8, 8)
        val image = surface.makeImageSnapshot()
        return requireNotNull(image.encodeToData()?.bytes)
    }

    private fun sha1(s: String): String = MessageDigest.getInstance("SHA-1")
        .digest(s.lowercase(Locale.ROOT).toByteArray())
        .joinToString("") { "%02x".format(Locale.ROOT, it) }

    @Test
    fun `ImageLoader caches remote images in memory without refetching`() = runBlocking {
        val dir = Files.createTempDirectory("harmony-img-test").toFile()
        val calls = AtomicInteger(0)
        val png = samplePngBytes()
        val loader = ImageLoader(CoverCache(dir)) {
            calls.incrementAndGet()
            png
        }
        val art = Art.Url("https://example.org/artist.png")

        assertNull(loader.cached(art))
        val first = loader.load(art)
        val second = loader.load(art)

        assertNotNull(first)
        assertEquals(first, second)
        assertNotNull(loader.cached(art))
        assertEquals(1, calls.get())
    }

    @Test
    fun `ImageLoader negative-caches failed remote URL within TTL`() = runBlocking {
        val dir = Files.createTempDirectory("harmony-img-fail-test").toFile()
        val calls = AtomicInteger(0)
        val loader = ImageLoader(CoverCache(dir)) {
            calls.incrementAndGet()
            null
        }
        val art = Art.Url("https://example.org/missing.png")

        assertNull(loader.load(art))
        assertNull(loader.load(art))
        assertEquals(1, calls.get())
    }

    @Test
    fun `OnlineInfo artistImage prefers thumbnail from disk cache and warms synchronous memory cache`() = runBlocking {
        val dir = Files.createTempDirectory("harmony-online-test").toFile()
        val artistName = "Miles Davis"
        val cacheFile = File(dir, "artist-${sha1(artistName)}.json")
        cacheFile.writeText(
            JSONObject()
                .put("image", "https://upload.wikimedia.org/full.jpg")
                .put("thumb", "https://upload.wikimedia.org/thumb.jpg")
                .toString(),
        )

        val online = OnlineInfo(dir, enabled = { false })
        assertNull(online.cachedArtistImage(artistName))

        val resolved = online.artistImage(artistName)
        assertEquals("https://upload.wikimedia.org/thumb.jpg", resolved)
        assertEquals("https://upload.wikimedia.org/thumb.jpg", online.cachedArtistImage(artistName))

        // Falls back to original image when thumb is absent
        val other = "John Coltrane"
        File(dir, "artist-${sha1(other)}.json").writeText(
            JSONObject().put("image", "https://upload.wikimedia.org/coltrane.jpg").toString(),
        )
        assertEquals("https://upload.wikimedia.org/coltrane.jpg", online.artistImage(other))
        assertEquals("https://upload.wikimedia.org/coltrane.jpg", online.cachedArtistImage(other))
    }
}
