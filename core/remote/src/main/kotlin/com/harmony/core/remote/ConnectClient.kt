package com.harmony.core.remote

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Refused by the computer: not paired any more, or a wrong code. */
class ConnectRefused(message: String) : IOException(message)

/**
 * The computer ended this session: stopped there, another phone took over, or
 * it gave up waiting for this phone. [reason] is its word for which
 * ("stopped_on_computer", "replaced", "lost", ...).
 */
class ConnectSessionEnded(val reason: String) : IOException("session ended: $reason")

/**
 * The phone's side of Connect: talks to one computer. Blocking; call it off
 * the main thread.
 */
class ConnectClient(
    val host: String,
    val port: Int,
    @Volatile var token: String? = null,
    private val timeoutMs: Int = 4_000,
    /** This session's id ([Connect.SESSION_HEADER]); null sends none, as older phones did. */
    val session: String? = null,
) {
    private val activeSockets = ConcurrentHashMap<Socket, Thread>()

    /** Aborts any blocking socket I/O currently running on [thread] through this client. */
    internal fun cancelThread(thread: Thread) {
        for ((socket, owner) in activeSockets) {
            if (owner === thread) runCatching { socket.close() }
        }
    }

    /** Aborts all blocking socket I/O currently in flight on this client. */
    internal fun cancelInFlight() {
        for (socket in activeSockets.keys) {
            runCatching { socket.close() }
        }
    }
    fun info(): PcInfo = PcInfo.fromJson(call("GET", Connect.PATH_INFO, null, auth = false), host)
        ?: throw IOException("not a Harmony computer")

    /** Pairs with the code shown on the computer; returns the token (also kept in [token]). */
    fun pair(code: String, phoneName: String): String {
        val reply = JSONObject(call("POST", Connect.PATH_PAIR, PairRequest(code, phoneName).toJson(), auth = false))
        return reply.getString("token").also { token = it }
    }

    fun play(request: PlayRequest): RemoteStatus? = RemoteStatus.fromJson(call("POST", Connect.PATH_PLAY, request.toJson()))

    fun control(request: ControlRequest): RemoteStatus? = RemoteStatus.fromJson(call("POST", Connect.PATH_CONTROL, request.toJson()))

    fun volume(volume: Float) {
        call("POST", Connect.PATH_VOLUME, VolumeRequest(volume).toJson())
    }

    /** The last press on the computer that arrived here; it keeps the later ones until they do too. */
    @Volatile private var seenRequests = 0L

    fun status(): RemoteStatus =
        (RemoteStatus.fromJson(call("GET", Connect.PATH_STATUS + "?seen=" + seenRequests, null)) ?: throw IOException("unreadable status"))
            .also { seenRequests = it.requestsSeq }

    fun disconnect() {
        runCatching { call("POST", Connect.PATH_DISCONNECT, "{}") }
    }

    /**
     * Universal Queue: sends [commands] (resends included) and returns each
     * one's answer by command id. Throws on a computer without the queue (404).
     */
    fun queueCommands(commands: List<com.harmony.core.remote.queue.QueueCommand>): Map<String, com.harmony.core.remote.queue.CommandOutcome> {
        val body = JSONObject().put("commands", org.json.JSONArray().apply {
            commands.forEach { put(com.harmony.core.remote.queue.QueueJson.command(it)) }
        })
        val reply = JSONObject(call("POST", Connect.PATH_QUEUE_COMMANDS, body.toString())).getJSONArray("outcomes")
        return (0 until reply.length()).mapNotNull { i ->
            val o = reply.getJSONObject(i)
            com.harmony.core.remote.queue.QueueJson.outcome(o.getJSONObject("outcome"))?.let { o.getString("id") to it }
        }.toMap()
    }

    /**
     * Universal Queue: what changed after revision [from], waiting up to
     * [waitMs] on the computer when nothing has. Null when the answer holds
     * something this version can't read (then ask from -1, for the whole queue).
     */
    fun queueSince(from: Long, waitMs: Long): com.harmony.core.remote.queue.QueueDelta? {
        val text = call("GET", Connect.PATH_QUEUE_SINCE + "?from=" + from + "&wait=" + waitMs, null, readTimeoutMs = timeoutMs + waitMs.toInt())
        return com.harmony.core.remote.queue.QueueJson.delta(JSONObject(text))
    }

    /** The phone link: what this phone plays now. Throws on a computer without the link (404). */
    fun linkState(nowPlaying: PhoneNowPlaying) {
        call("POST", PhoneLinkPaths.PATH_STATE, nowPlaying.toJson())
    }

    /** The phone link: the presses on the computer after [after], waiting up to [waitMs] for one. */
    fun linkCommands(after: Long, waitMs: Long): LinkCommands =
        LinkCommands.fromJson(call("GET", PhoneLinkPaths.PATH_COMMANDS + "?after=" + after + "&wait=" + waitMs, null, readTimeoutMs = timeoutMs + waitMs.toInt()))
            ?: throw IOException("unreadable commands")

    /** The phone link ends: the computer stops showing this phone. */
    fun linkEnd() {
        runCatching { call("POST", PhoneLinkPaths.PATH_END, "{}") }
    }

    /**
     * One request over a plain socket. Not HttpURLConnection: on Android that
     * refuses unencrypted HTTP unless the whole app allows it, and this only
     * ever talks to a computer on the home network.
     */
    private fun call(method: String, path: String, body: String?, auth: Boolean = true, readTimeoutMs: Int = timeoutMs): String {
        val bytes = body?.toByteArray(Charsets.UTF_8)
        val socket = Socket()
        val caller = Thread.currentThread()
        activeSockets[socket] = caller
        try {
            if (caller.isInterrupted) throw IOException("cancelled")
            socket.use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                s.soTimeout = readTimeoutMs
                val head = StringBuilder()
                    .append(method).append(' ').append(path).append(" HTTP/1.1\r\n")
                    .append("Host: ").append(host).append(':').append(port).append("\r\n")
                    .append("Connection: close\r\n")
                if (auth) token?.let { head.append(Connect.TOKEN_HEADER).append(": ").append(it).append("\r\n") }
                if (auth) session?.let { head.append(Connect.SESSION_HEADER).append(": ").append(it).append("\r\n") }
                if (bytes != null) {
                    head.append("Content-Type: application/json; charset=utf-8\r\n")
                    head.append("Content-Length: ").append(bytes.size).append("\r\n")
                }
                head.append("\r\n")
                val out = s.getOutputStream()
                out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
                if (bytes != null) out.write(bytes)
                out.flush()
                val input = BufferedInputStream(s.getInputStream())
                val status = readLine(input) ?: throw IOException("no answer")
                val code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("bad answer: $status")
                var length = -1L
                var totalHeaders = 0
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    totalHeaders += line.length
                    if (totalHeaders > MAX_HEADER_BYTES) throw IOException("headers too large")
                    val colon = line.indexOf(':')
                    if (colon > 0 && line.substring(0, colon).trim().lowercase(Locale.ROOT) == "content-length") {
                        val parsed = line.substring(colon + 1).trim().toLongOrNull()
                        if (parsed == null || parsed < 0L) throw IOException("bad content-length")
                        length = parsed
                    }
                }
                if (length > MAX_ANSWER_BYTES) throw IOException("answer too large")
                val payload = if (length >= 0L) readExactly(input, length.toInt()) else readBounded(input, MAX_ANSWER_BYTES)
                val text = String(payload, Charsets.UTF_8)
                if (code == 403) throw ConnectRefused(text.ifEmpty { "refused" })
                if (code == Connect.SESSION_ENDED) throw ConnectSessionEnded(text.trim().ifEmpty { "ended" })
                if (code !in 200..299) throw IOException("HTTP $code: $text")
                return text
            }
        } finally {
            activeSockets.remove(socket)
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString()
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > MAX_HEADER_BYTES) throw IOException("header too long")
        }
    }

    private fun readExactly(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = input.read(buf, read, n - read)
            if (r < 0) throw IOException("cut short")
            read += r
        }
        return buf
    }

    private fun readBounded(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        while (true) {
            val r = input.read(buf)
            if (r < 0) return out.toByteArray()
            if (out.size() + r > maxBytes) throw IOException("answer too large")
            out.write(buf, 0, r)
        }
    }

    private companion object {
        const val MAX_HEADER_BYTES = 16 * 1024
        const val MAX_ANSWER_BYTES = 8 * 1024 * 1024
    }
}
