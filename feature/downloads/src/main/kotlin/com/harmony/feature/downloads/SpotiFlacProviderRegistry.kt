package com.harmony.feature.downloads

import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONObject

internal data class ProviderPackage(
    val id: String,
    val displayName: String,
    val version: String,
    val url: String,
    val sha256: String,
)

internal data class RegistrySnapshot(
    val packages: List<ProviderPackage>,
    val updatedAt: String,
    val source: String,
) {
    val fingerprint: String
        get() {
            val value = packages.joinToString("|") { "${it.id}:${it.version}:${it.sha256}" }
            return MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(Locale.US, it.toInt() and 0xff) }.take(16)
        }
    val summary: String
        get() = "$source; updated=$updatedAt; fingerprint=$fingerprint; " +
            packages.joinToString { "${it.id}@${it.version}" }
}

/** Official registry discovery, cached, with an immutable snapshot for network/registry failures. */
internal object SpotiFlacProviderRegistry {
    const val OFFICIAL_REGISTRY_URL =
        "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/main/registry.json"
    const val FALLBACK_COMMIT = "8070d641823881d863079b107b4b21914ec2c723"
    val priority = listOf("tidal-web", "qobuz-web", "deezer", "amazon")
    private val names = mapOf("tidal-web" to "Tidal", "qobuz-web" to "Qobuz", "deezer" to "Deezer", "amazon" to "Amazon Music")
    private val filenames = mapOf("tidal-web" to "tidal-web.sflx", "qobuz-web" to "qobuz-web.sflx", "deezer" to "deezer.sflx", "amazon" to "amzn.sflx")
    private val officialRepositories = setOf(
        "mornyeapp/mornye-extension", "zarzet/spotiflac-extension", "spotiflacapp/spotiflac-extension",
    )

    // Versions and SHA-256 values match registry.json and the package bytes at
    // FALLBACK_COMMIT. A fixed hash must never be paired with a mutable /main URL.
    // These need Mornye 5.6.0. Tidal before 1.2.16 gets HTTP 401 on every search.
    val fallbackPackages: List<ProviderPackage> = listOf(
        pinned("tidal-web", "1.2.25", "0a9159566186a76c13e0bdc6a53bb1ba990ff3b366e40b2f48ed8295d840a414"),
        pinned("qobuz-web", "1.2.33", "c2ffd236d1789f8f053fbf1a0a3cc6f8dc517ed223b2ec1be37ccffc7d44da0d"),
        pinned("deezer", "1.3.15", "f0d41d0ce182f60053b22a1ff919133455c79d73d800a469790a7f67e9ab6c2a"),
        pinned("amazon", "2.3.26", "0ca5cfe13b2cd36f92c2dba9b8ddb99c13c2fd5c34c227ed4beaed69389765c3"),
    )

    private fun pinned(id: String, version: String, hash: String) = ProviderPackage(
        id = id,
        displayName = names.getValue(id),
        version = version,
        url = "https://raw.githubusercontent.com/mornyeapp/Mornye-Extension/$FALLBACK_COMMIT/extensions/${filenames.getValue(id)}",
        sha256 = hash,
    )

    fun resolve(fetch: () -> String): RegistrySnapshot = resolve("", null, fetch)

    /**
     * The registry for a runtime of [appVersion]: from [cache] while it is
     * fresh, else fetched (and cached); when it cannot be fetched, the stale
     * cached copy, and only then the packages pinned in this build.
     */
    fun resolve(appVersion: String, cache: SpotiFlacRegistryCache?, fetch: () -> String): RegistrySnapshot {
        cache?.fresh()?.let { text ->
            runCatching { parse(text, appVersion) }.getOrNull()?.let { return it.copy(source = "${it.source} (cached)") }
        }
        return runCatching {
            val text = fetch()
            parse(text, appVersion).also { cache?.write(text) }
        }.getOrElse { failure ->
            val reason = failure.message ?: failure.javaClass.simpleName
            cache?.read()?.let { text ->
                runCatching { parse(text, appVersion) }.getOrNull()
                    ?.let { return it.copy(source = "cached registry (stale) after registry error: $reason") }
            }
            RegistrySnapshot(
                packages = fallbackPackages,
                updatedAt = "bundled-fallback",
                source = "bundled fallback after registry error: $reason",
            )
        }
    }

    /**
     * [appVersion] is the runtime's version ("" = unknown): a package that
     * needs a newer one cannot load, so its entry is left out and the provider
     * keeps the pinned package instead.
     */
    fun parse(raw: String, appVersion: String = ""): RegistrySnapshot {
        val root = JSONObject(raw)
        val extensions = root.optJSONArray("extensions") ?: error("registry has no extensions array")
        val byId = mutableMapOf<String, ProviderPackage>()
        for (index in 0 until extensions.length()) {
            val node = extensions.optJSONObject(index) ?: continue
            val id = node.optString("id").trim()
            if (id !in priority || !node.optString("category").equals("download", ignoreCase = true)) continue
            val url = node.optString("download_url").trim()
            val hash = node.optString("sha256").trim().lowercase(Locale.ROOT)
            val version = node.optString("version").trim()
            if (!isTrustedProviderUrl(url, id) || !hash.matches(Regex("[0-9a-f]{64}")) || version.isBlank()) continue
            val needs = node.optString("min_app_version").ifBlank { node.optString("minAppVersion") }.trim()
            if (appVersion.isNotBlank() && needs.isNotBlank() &&
                SpotiFlacProviderGate.compareVersions(needs, appVersion) > 0) continue
            byId[id] = ProviderPackage(id, names.getValue(id), version, url, hash)
        }
        return RegistrySnapshot(
            packages = priority.map { id -> byId[id] ?: fallbackPackages.first { it.id == id } },
            updatedAt = root.optString("updated_at").ifBlank { "unknown" },
            source = "official Mornye extension registry",
        )
    }

    fun isTrustedProviderUrl(raw: String, id: String): Boolean = runCatching {
        val uri = URI(raw)
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals("raw.githubusercontent.com", ignoreCase = true) ||
            uri.rawUserInfo != null || uri.port != -1 || uri.rawQuery != null || uri.rawFragment != null ||
            uri.rawPath != uri.path) return@runCatching false
        val parts = uri.path.removePrefix("/").split("/")
        parts.size == 5 &&
            "${parts[0]}/${parts[1]}".lowercase(Locale.ROOT) in officialRepositories &&
            parts[2].matches(Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*")) &&
            parts[3] == "extensions" && parts[4] == filenames[id]
    }.getOrDefault(false)
}
