package com.harmony.core.common.online

import java.io.DataInputStream
import java.io.IOException
import java.net.Proxy
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** The connection code copied from the user's Python process. Only the address is displayable. */
data class OnlineMixServer private constructor(val code: String) {
    val address = code.substringBefore('/')
    val isOnThisDevice get() = address.startsWith("127.")
    private val fingerprint = code.substringAfter('/').substringBefore('/')
    val cacheId = fingerprint.take(16)

    override fun toString() = address

    private val sockets by lazy {
        val pinned = object : X509TrustManager {
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()

            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                throw CertificateException("Client certificates are not supported")
            }

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                val certificate = chain.firstOrNull() ?: throw CertificateException("Missing certificate")
                certificate.checkValidity()
                val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
                val pin = fingerprint.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                if (!MessageDigest.isEqual(digest, pin)) throw CertificateException("Online Mix server changed")
            }
        }
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(pinned), null) }.socketFactory
    }

    /** Keep platform hostname verification. A redirect must never carry the pairing token. */
    fun open(path: String): HttpsURLConnection {
        require(path.startsWith("/v1/"))
        return (URL("https://$address$path").openConnection(Proxy.NO_PROXY) as HttpsURLConnection).apply {
            sslSocketFactory = sockets
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 3_500
            readTimeout = 5_000
            setRequestProperty("Authorization", "Bearer ${code.substringAfterLast('/')}")
            setRequestProperty("Accept-Encoding", "identity")
        }
    }

    companion object {
        fun readReply(connection: HttpsURLConnection): String {
            val length = connection.contentLength
            if (length !in 1..8192) throw IOException("Invalid Online Mix reply size")
            val bytes = ByteArray(length)
            DataInputStream(connection.inputStream).use { it.readFully(bytes) }
            return bytes.toString(Charsets.UTF_8)
        }

        private val format = Regex("""((?:\d{1,3}\.){3}\d{1,3}):(\d{1,5})/[a-f0-9]{64}/[a-f0-9]{32}""")

        fun parse(input: String): OnlineMixServer? {
            val value = input.trim()
            val match = format.matchEntire(value) ?: return null
            val parts = match.groupValues[1].split('.').map { it.toInt() }
            if (parts.any { it !in 0..255 } || parts.joinToString(".") != match.groupValues[1]) return null
            val local = parts[0] == 10 || parts[0] == 127 ||
                (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31)
            if (!local || match.groupValues[2].toInt() !in 1..65535) return null
            return OnlineMixServer(value)
        }
    }
}
