@file:Suppress("DEPRECATION")

package com.harmony.feature.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.shadows.ShadowStatFs
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpotiFlacVerificationFlowTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var engine: SpotiFlacDownloadEngine

    private val authChecks = mutableListOf<String>()
    private val downloadRequests = mutableListOf<String>()
    private val callbackEvents = mutableListOf<String>()

    private var authReply: (String) -> String = { extensionId ->
        """{"extension_id":"$extensionId","auth_url":"https://example.org/verify/$extensionId","callback_url":"mornye://callback"}"""
    }
    private var downloadReply: (JSONObject) -> String = { request ->
        val service = request.getString("service")
        """{"success":false,"error_type":"verification_required","service":"$service","auth_url":"https://example.org/verify/$service"}"""
    }
    private var resolveStateReply: (String) -> String = { "tidal-web" }
    private var consumeStateReply: (String) -> String = { "tidal-web" }
    private var invokeActionReply: (String, String) -> String = { _, _ -> """{"success":true}""" }

    private val backend = object : SpotiFlacBackend by createSpotiFlacBackend() {
        override fun resetDownloadCancel(itemId: String) = Unit
        override fun cancelDownload(itemId: String) = Unit
        override fun clearItemProgress(itemId: String) = Unit
        override fun getAllDownloadProgress() = "{}"
        override fun resolveCallbackState(state: String): String {
            callbackEvents += "resolve:$state"
            return resolveStateReply(state)
        }
        override fun consumeCallbackState(state: String): String {
            callbackEvents += "consume:$state"
            return consumeStateReply(state)
        }
        override fun setSessionGrant(extensionId: String, grant: String) {
            callbackEvents += "setGrant:$extensionId"
        }
        override fun invokeAction(extensionId: String, action: String): String {
            callbackEvents += "invoke:$extensionId:$action"
            return invokeActionReply(extensionId, action)
        }
        override fun pendingAuthJson(extensionId: String): String {
            authChecks += extensionId
            return authReply(extensionId)
        }
        override fun downloadByStrategy(requestJson: String): String {
            val request = JSONObject(requestJson)
            downloadRequests += request.getString("service")
            return downloadReply(request)
        }
    }

    @Before
    fun setUp() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)!!
        shadowOf(connectivity).setActiveNetworkInfo(
            ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, ConnectivityManager.TYPE_WIFI, 0, true, true),
        )
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork!!, capabilities)
        ShadowStatFs.registerStats(context.cacheDir, 2_000_000, 1_000_000, 1_000_000)

        engine = SpotiFlacDownloadEngine(context)
        ReflectionHelpers.setField(engine, "backend", backend)
        ReflectionHelpers.setField(engine, "initialized", true)
        ReflectionHelpers.setField(
            engine,
            "availableProviders",
            listOf("tidal-web", "qobuz-web", "deezer", "amazon"),
        )
        engine.setParallelDownloadsEnabled(false)
    }

    @Test
    fun verifiedSourceTimeoutDoesNotAskToVerifyNextUnverifiedSource() = runBlocking {
        downloadReply = { request ->
            val service = request.getString("service")
            if (service == "tidal-web") {
                """{"success":false,"error_type":"timeout","error":"stream resolution timeout"}"""
            } else {
                """{"success":false,"error_type":"verification_required","service":"$service","auth_url":"https://example.org/verify/$service"}"""
            }
        }

        val song = IdentifiedTrack("Mira Sol", "Harbour", "Harbour", tidalId = "77")
        val failure = runCatching {
            engine.download(song, SpotiFlacOutputFormat.FLAC_LOSSLESS) {}
        }.exceptionOrNull()

        assertTrue(failure.toString(), failure is SpotiFlacException)
        failure as SpotiFlacException
        assertEquals("timeout", failure.errorType)
        assertEquals("qobuz-web", engine.setAsideVerification.value?.providerId)
    }

    @Test
    fun verifiedSourceBusyWaitsOnBackoffInsteadOfAskingNextSourceCheck() = runBlocking {
        authReply = { "" }
        assertTrue(engine.getVerificationChallenge("tidal-web").usable)
        assertTrue(engine.activeKeyExpiries.value.containsKey("tidal-web"))
        authReply = { extensionId ->
            """{"extension_id":"$extensionId","auth_url":"https://example.org/verify/$extensionId","callback_url":"mornye://callback"}"""
        }

        downloadReply = { request ->
            val service = request.getString("service")
            if (service == "tidal-web") {
                """{"success":false,"error_type":"network","error":"HTTP request timeout exceeded; Server busy, retry shortly"}"""
            } else {
                """{"success":false,"error_type":"verification_required","service":"$service","auth_url":"https://example.org/verify/$service"}"""
            }
        }

        val song = IdentifiedTrack("Mira Sol", "Harbour", "Harbour", tidalId = "77")
        val failure = runCatching {
            engine.download(song, SpotiFlacOutputFormat.FLAC_LOSSLESS) {}
        }.exceptionOrNull()

        assertTrue(failure.toString(), failure is SpotiFlacException)
        failure as SpotiFlacException
        assertEquals("rate_limit", failure.errorType)
        assertEquals("qobuz-web", engine.setAsideVerification.value?.providerId)
    }

    @Test
    fun verifiedSourceNotFoundStillSurfacesNextSourceVerification() = runBlocking {
        downloadReply = { request ->
            val service = request.getString("service")
            if (service == "tidal-web") {
                """{"success":false,"error_type":"song_not_found","error":"track not found on tidal"}"""
            } else {
                """{"success":false,"error_type":"verification_required","service":"$service","auth_url":"https://example.org/verify/$service"}"""
            }
        }

        val song = IdentifiedTrack("Mira Sol", "Harbour", "Harbour", tidalId = "77")
        val failure = runCatching {
            engine.download(song, SpotiFlacOutputFormat.FLAC_LOSSLESS) {}
        }.exceptionOrNull()

        assertTrue(failure.toString(), failure is SpotiFlacException)
        failure as SpotiFlacException
        assertEquals("verification_required", failure.errorType)
        assertEquals("qobuz-web", failure.provider)
        assertTrue(failure.otherSourceCheckedTrack)
    }

    @Test
    fun signedSessionCallbackRetriesTransientExchangeFailureWithoutLosingStateNonce() = runBlocking {
        var completeAttempts = 0
        invokeActionReply = { _, _ ->
            completeAttempts++
            if (completeAttempts == 1) {
                throw IllegalStateException("connection reset by peer")
            }
            """{"success":true}"""
        }

        val result = engine.acceptExternalVerificationCallback(
            "mornye://session-grant?state=nonce123&grant=grant123",
        )

        assertTrue(result.message, result.accepted)
        assertEquals("tidal-web", result.providerId)
        assertEquals(2, completeAttempts)
        assertTrue(engine.activeKeyExpiries.value.containsKey("tidal-web"))
        assertEquals(
            listOf(
                "resolve:nonce123",
                "setGrant:tidal-web",
                "invoke:tidal-web:completeGrant",
                "setGrant:tidal-web",
                "invoke:tidal-web:completeGrant",
                "consume:nonce123",
            ),
            callbackEvents,
        )
    }

    @Test
    fun autoVerifyStopsAtFirstUsableProviderWithoutHammeringFallbacks() = runBlocking {
        authReply = { extensionId ->
            if (extensionId == "tidal-web") {
                ""
            } else {
                """{"extension_id":"$extensionId","auth_url":"https://example.org/verify/$extensionId","callback_url":"mornye://callback"}"""
            }
        }

        val first = engine.verifyAllProviders(forceRefresh = false)
        assertEquals(listOf("tidal-web"), authChecks)
        assertTrue(first.first { it.providerId == "tidal-web" }.usable)
        assertFalse(first.first { it.providerId == "qobuz-web" }.usable)

        authChecks.clear()
        val second = engine.verifyAllProviders(forceRefresh = false)
        assertTrue(authChecks.isEmpty())
        assertTrue(second.first { it.providerId == "tidal-web" }.usable)

        authChecks.clear()
        val forced = engine.verifyAllProviders(forceRefresh = true)
        assertEquals(listOf("tidal-web", "qobuz-web", "deezer", "amazon"), authChecks)
        assertTrue(forced.first { it.providerId == "tidal-web" }.usable)
        assertTrue(forced.first { it.providerId == "qobuz-web" }.pending)
    }
}
