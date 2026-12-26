package com.harmony.feature.downloads

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SpotiFlacProviderRegistryTest {
    private val deezer = SpotiFlacProviderRegistry.fallbackPackages.first { it.id == "deezer" }

    private fun entry(url: String = deezer.url, hash: String = deezer.sha256, version: String = deezer.version) =
        JSONObject().put("id", "deezer").put("category", "download")
            .put("version", version).put("sha256", hash).put("download_url", url)

    private fun registry(vararg entries: JSONObject) =
        JSONObject().put("extensions", JSONArray(entries.toList())).toString()

    @Test fun fallbackIsOneCompleteImmutableOfficialSnapshot() {
        val expected = mapOf(
            "tidal-web" to Pair("1.2.25", "0a9159566186a76c13e0bdc6a53bb1ba990ff3b366e40b2f48ed8295d840a414"),
            "qobuz-web" to Pair("1.2.33", "c2ffd236d1789f8f053fbf1a0a3cc6f8dc517ed223b2ec1be37ccffc7d44da0d"),
            "deezer" to Pair("1.3.15", "f0d41d0ce182f60053b22a1ff919133455c79d73d800a469790a7f67e9ab6c2a"),
            "amazon" to Pair("2.3.26", "0ca5cfe13b2cd36f92c2dba9b8ddb99c13c2fd5c34c227ed4beaed69389765c3"),
        )
        assertEquals(expected.keys, SpotiFlacProviderRegistry.fallbackPackages.map { it.id }.toSet())
        for (item in SpotiFlacProviderRegistry.fallbackPackages) {
            assertEquals(expected.getValue(item.id), Pair(item.version, item.sha256))
            assertTrue(item.url.contains("/8070d641823881d863079b107b4b21914ec2c723/extensions/"))
            assertTrue(SpotiFlacProviderRegistry.isTrustedProviderUrl(item.url, item.id))
        }
        assertEquals(
            "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json",
            SpotiFlacProviderRegistry.OFFICIAL_REGISTRY_URL,
        )
    }

    @Test fun deadOrMalformedRegistryUsesCompletePinnedFallback() {
        for (fetch in listOf<() -> String>(
            { throw IOException("HTTP 404") },
            { "not JSON" },
            { "{}" },
        )) {
            val result = SpotiFlacProviderRegistry.resolve(fetch)
            assertEquals(SpotiFlacProviderRegistry.fallbackPackages, result.packages)
            assertEquals("bundled-fallback", result.updatedAt)
        }
    }

    @Test fun missingProvidersUsePinnedFallbackWhileValidEntriesUpdate() {
        val newHash = "a".repeat(64)
        val result = SpotiFlacProviderRegistry.parse(registry(entry(hash = newHash, version = "1.3.8")))
        assertEquals(SpotiFlacProviderRegistry.priority, result.packages.map { it.id })
        assertEquals(newHash, result.packages.first { it.id == "deezer" }.sha256)
        for (item in result.packages.filter { it.id != "deezer" }) {
            assertEquals(SpotiFlacProviderRegistry.fallbackPackages.first { it.id == item.id }, item)
        }
        val fallback = SpotiFlacProviderRegistry.resolve { throw IOException() }
        assertNotEquals("New pins must not load the old runtime cache", fallback.fingerprint, result.fingerprint)
    }

    @Test fun invalidHashVersionOrSourceCannotOverrideFallback() {
        for (invalid in listOf(entry(hash = "bad"), entry(version = ""), entry(url = "https://raw.githubusercontent.com/attacker/repo/main/extensions/deezer.sflx"))) {
            val result = SpotiFlacProviderRegistry.parse(registry(invalid))
            assertEquals(deezer, result.packages.first { it.id == "deezer" })
        }
    }

    @Test fun onlyOfficialRepositoryAndExactProviderFilenameAreTrusted() {
        for (ownerRepo in listOf("mornyeapp/Mornye-Extension", "zarzet/SpotiFLAC-Extension", "spotiflacapp/SpotiFLAC-Extension")) {
            assertTrue(SpotiFlacProviderRegistry.isTrustedProviderUrl(
                "https://raw.githubusercontent.com/$ownerRepo/main/extensions/deezer.sflx", "deezer",
            ))
        }
        val root = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/extensions/"
        for (url in listOf(
            root + "qobuz-web.sflx", root + "deezer.sflx?token=x", root + "deezer.sflx#fragment",
            root + "../extensions/deezer.sflx", root + "%64eezer.sflx",
            root.replace("/Mornye-Extension/", "/Mornye-Extension-evil/") + "deezer.sflx",
            root.replace("/mornyeapp/", "/attacker/") + "deezer.sflx",
            root.replace("https:", "http:") + "deezer.sflx",
            root.replace("https://", "https://user@") + "deezer.sflx",
            root.replace(".com/", ".com:443/") + "deezer.sflx",
            root.replace("raw.githubusercontent.com", "raw.githubusercontent.com.evil.test") + "deezer.sflx",
        )) assertFalse(url, SpotiFlacProviderRegistry.isTrustedProviderUrl(url, "deezer"))
    }
}
