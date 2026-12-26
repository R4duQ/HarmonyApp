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
            "tidal-web" to Pair("1.2.23", "9980e78e9e02407083b650769a30f37fbb54bb971408610314591c646d54ce8c"),
            "qobuz-web" to Pair("1.2.31", "bec6e822c45194a4bf6d13d19992156416866078b94588be9cde2c2dad01bded"),
            "deezer" to Pair("1.3.13", "9bc9e7d33088b9a0292c8a455dea8603c74ef072424cf4cc3938c272d2a47498"),
            "amazon" to Pair("2.3.24", "8735bb2dcdeb12d17a0fabf28f8143e4d86f0330a546fce2d2d2b73289a1f643"),
        )
        assertEquals(expected.keys, SpotiFlacProviderRegistry.fallbackPackages.map { it.id }.toSet())
        for (item in SpotiFlacProviderRegistry.fallbackPackages) {
            assertEquals(expected.getValue(item.id), Pair(item.version, item.sha256))
            assertTrue(item.url.contains("/4065e4e5449dc3ab5d58020047db2a43780e2a34/extensions/"))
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
