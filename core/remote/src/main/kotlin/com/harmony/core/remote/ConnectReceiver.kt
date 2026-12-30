package com.harmony.core.remote

import java.security.SecureRandom
import java.util.UUID

/** What the computer does with what the phone asks: the player behind [ConnectReceiver]. */
interface RemoteRenderer {
    fun play(request: PlayRequest)
    fun control(request: ControlRequest)
    fun setVolume(volume: Float)
    /** Now, including anything pressed on the computer since the last call. */
    fun status(): RemoteStatus
    /** The phone let go (it took the music back, or it's going away, or it was lost). */
    fun disconnect(phoneName: String?)

    /**
     * Whether the phone of the current session answers ([PhoneLink.Connected]),
     * has gone quiet ([PhoneLink.Reconnecting]) or is gone ([PhoneLink.None]).
     */
    fun linkChanged(link: PhoneLink) {}
}

/**
 * Who may play on this computer. A phone pairs once with the four-digit
 * [code] on screen and gets a token; [tokens] are kept by the app between
 * runs (see [onTokensChanged]). The code changes after each pairing.
 */
class Pairing(
    initialTokens: Map<String, String> = emptyMap(),
    /** Milliseconds, monotonic. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** The code on screen changed without a phone pairing (too many wrong ones). */
    private val onCodeChanged: () -> Unit = {},
    private val onTokensChanged: (Map<String, String>) -> Unit = {},
) {
    private val random = SecureRandom()

    /** token -> phone name. */
    private val tokens = LinkedHashMap(initialTokens)

    @Volatile var code: String = newCode()
        private set

    /** Wrong codes since the last pause, the pauses in a row, and when the current one ends. */
    private var wrong = 0
    private var pauses = 0
    private var pausedUntil: Long? = null

    val phones: Map<String, String> @Synchronized get() = LinkedHashMap(tokens)

    /**
     * The token for a phone that knows the code, else null. Four digits are
     * soon guessed by a program, so after [MAX_WRONG] wrong ones the code
     * changes and nothing pairs for a while, longer each time.
     */
    @Synchronized
    fun pair(request: PairRequest): String? {
        pausedUntil?.let { if (clock() < it) return null }
        pausedUntil = null
        if (request.code.trim() != code) {
            if (++wrong >= MAX_WRONG) {
                wrong = 0
                pausedUntil = clock() + (FIRST_PAUSE_MS shl pauses).coerceAtMost(MAX_PAUSE_MS)
                if (pauses < 5) pauses++
                code = newCode()
                onCodeChanged()
            }
            return null
        }
        wrong = 0
        pauses = 0
        val token = UUID.randomUUID().toString()
        tokens[token] = request.phoneName
        code = newCode()
        onTokensChanged(LinkedHashMap(tokens))
        return token
    }

    @Synchronized
    fun phoneFor(token: String?): String? = token?.let { tokens[it] }

    @Synchronized
    fun forget(token: String) {
        if (tokens.remove(token) != null) onTokensChanged(LinkedHashMap(tokens))
    }

    @Synchronized
    fun forgetAll() {
        tokens.clear()
        code = newCode()
        onTokensChanged(emptyMap())
    }

    private fun newCode(): String = String.format("%04d", random.nextInt(10_000))

    companion object {
        const val MAX_WRONG = 5
        const val FIRST_PAUSE_MS = 30_000L
        const val MAX_PAUSE_MS = 600_000L
    }
}

/**
 * The computer's Connect endpoints, routed to a [RemoteRenderer]. Everything
 * but [Connect.PATH_INFO] and [Connect.PATH_PAIR] needs a paired token.
 *
 * It also keeps the phone session ([PhoneSessions]): which phone plays here,
 * and whether it still answers. [tick] (about once a second) notices a phone
 * that has gone quiet. Requests and [tick] go one at a time under one lock, so
 * a late request can't slip in between a session ending and the next one.
 */
class ConnectReceiver(
    private val info: () -> PcInfo,
    private val pairing: Pairing,
    private val renderer: RemoteRenderer,
    /** A phone has just paired or started playing, by name: for the computer's screen. */
    private val onPhone: (String) -> Unit = {},
    /** The session's state, for the computer's screen. Called under the lock: keep it quick. */
    onLink: (PhoneLink) -> Unit = {},
    log: (String) -> Unit = {},
    suspectAfterMs: Long = PhoneSessions.SUSPECT_AFTER_MS,
    lostAfterMs: Long = PhoneSessions.LOST_AFTER_MS,
    /** Milliseconds, monotonic. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /**
     * The Universal Queue this computer coordinates, looked up per request (it
     * can be switched on and off); null: not offered (404, as on older computers).
     */
    private val queue: () -> com.harmony.core.remote.queue.QueueService? = { null },
    /**
     * The computer's own songs for paired phones ([Connect.PATH_MEDIA]), by
     * id; null: none offered (404). Served outside the lock, so a long
     * transfer never holds up play, pause or the status; a transfer doesn't
     * keep a session alive either (only the phone's own requests do).
     */
    private val media: ((String) -> ServedMedia)? = null,
    /**
     * "Send to phone": this computer's offers to paired phones
     * ([com.harmony.core.remote.transfer.TransferPaths]); null: none (404).
     * Served outside the lock and apart from the playback session, like [media].
     */
    private val transfers: com.harmony.core.remote.transfer.TransferOutbox? = null,
    /**
     * The phone link ([PhoneLinkPaths]): a phone that plays itself shows here
     * and takes presses from here; null: not offered (404). Apart from the
     * playback session and outside the lock: the commands request is held.
     */
    private val links: PhoneLinks? = null,
    /** Compatibility with phones that advertised a second file port during a handoff. */
    private val prepareUsbPort: ((Int) -> Boolean)? = null,
) {
    private val lock = Any()
    /**
     * Next, previous, shuffle and repeat pressed here, numbered, until the
     * phone says it has them. The numbers go on from the clock, so a phone
     * that talked to this computer before it restarted never takes new ones for old.
     */
    private val presses = ArrayDeque<Pair<Long, RemoteRequest>>()
    private var pressSeq = System.currentTimeMillis()
    private var pressesFor = 0L

    private val sessions = PhoneSessions(suspectAfterMs, lostAfterMs, log) { link ->
        // Pressed for another session, or before the phone went quiet: stale by the time one is back.
        val session = (link as? PhoneLink.Connected)?.session ?: 0L
        if (session != pressesFor) presses.clear()
        pressesFor = session
        renderer.linkChanged(link)
        onLink(link)
    }

    /**
     * How the music is, for the phone. Only an answer to [Connect.PATH_STATUS]
     * [carries][carry] the presses: phones don't look for them elsewhere.
     * [seen] is the last press the phone has; null: an older phone, which
     * can't say, so what it is given counts as received.
     */
    private fun status(carry: Boolean = false, seen: Long? = null): HttpResponse {
        val now = renderer.status()
        now.requests.forEach { presses.addLast(++pressSeq to it) }
        if (!carry) return HttpResponse.json(now.copy(requests = emptyList()).toJson())
        if (seen != null) presses.removeAll { it.first <= seen }
        val answer = now.copy(requests = presses.map { it.second }, requestsSeq = pressSeq)
        if (seen == null) presses.clear()
        return HttpResponse.json(answer.toJson())
    }

    val link: PhoneLink get() = synchronized(lock) { sessions.link }

    fun handle(request: HttpRequest): HttpResponse {
        val token = request.header(Connect.TOKEN_HEADER)
        return when (request.path) {
            Connect.PATH_INFO -> HttpResponse.json(info().toJson())
            Connect.PATH_PAIR -> {
                val pair = PairRequest.fromJson(request.text) ?: return HttpResponse.text(400, "bad pairing request")
                val issued = pairing.pair(pair) ?: return HttpResponse.text(403, "wrong code")
                onPhone(pair.phoneName)
                HttpResponse.json(org.json.JSONObject().put("token", issued).put("name", info().name).toString())
            }
            else -> {
                if (request.path.startsWith(Connect.PATH_MEDIA)) return media(request, token ?: request.query[Connect.MEDIA_TOKEN])
                if (request.path.startsWith(com.harmony.core.remote.transfer.TransferPaths.PREFIX)) return transfer(request, token)
                val phone = pairing.phoneFor(token) ?: return HttpResponse.text(403, "not paired")
                if (request.path.startsWith(LINK_PREFIX)) return link(request, token!!)
                val phoneSession = request.header(Connect.SESSION_HEADER)?.trim()?.take(MAX_SESSION_ID)?.takeIf { it.isNotEmpty() }
                if (request.path == Connect.PATH_QUEUE_COMMANDS || request.path == Connect.PATH_QUEUE_SINCE) {
                    return queue(request, token!!, phoneSession)
                }
                // Prepare the file route before the renderer tries to open the stream.
                // This may involve adb, so do it outside the lock used by control/status.
                val play = if (request.path == Connect.PATH_PLAY) {
                    val play = PlayRequest.fromJson(request.text) ?: return HttpResponse.text(400, "bad play request")
                    val urls = (sequenceOf(play.track) + play.upNext.asSequence()).flatMap { sequenceOf(it.url, it.artUrl) }
                    if (!filesReady(request, urls)) return HttpResponse.text(503, "USB audio port unavailable")
                    play
                } else null
                synchronized(lock) { paired(request, token!!, phoneSession, phone, play) }
            }
        }
    }

    private fun filesReady(request: HttpRequest, urls: Sequence<String?>): Boolean {
        val prepare = prepareUsbPort ?: return true
        if (request.from?.isLoopbackAddress != true) return true
        // Only a paired, local request for a phone file can ask for a compatibility route.
        // /media/ goes the other way, from the computer's own library.
        val ports = urls.filterNotNull().mapNotNull { url ->
            usbFileUrl.find(url)?.groupValues?.get(1)?.toIntOrNull()
        }.distinct().take(2).toList()
        if (ports.size > 1) return false
        val port = ports.singleOrNull() ?: return true
        return port == Connect.PHONE_FILES_PORT || (port in 1024..65535 && prepare(port))
    }

    private val usbFileUrl = Regex("^http://127\\.0\\.0\\.1:([0-9]{1,5})/(?:track/|art/|libart/|library\\?)")

    private fun paired(request: HttpRequest, token: String, phoneSession: String?, phone: String, play: PlayRequest?): HttpResponse {
        val now = clock()
        if (play != null) {
            if (play.followUp) {
                // A follow-up only catches up with a session; it never starts one over another.
                when (val v = sessions.check(token, phoneSession, now)) {
                    PhoneSessions.Verdict.Current -> Unit
                    PhoneSessions.Verdict.NoSession -> sessions.begin(token, phoneSession, phone, now)
                    is PhoneSessions.Verdict.Ended -> return ended(v.reason)
                }
            } else {
                sessions.begin(token, phoneSession, phone, now)
            }
            onPhone(phone)
            renderer.play(play)
            return status()
        }
        val verdict = sessions.check(token, phoneSession, now)
        if (request.path == Connect.PATH_DISCONNECT) {
            // A late disconnect from an old session must not end the one after it.
            if (verdict is PhoneSessions.Verdict.Ended) return HttpResponse.empty()
            sessions.end(LinkEnd.DISCONNECTED_BY_PHONE, now)
            renderer.disconnect(phone)
            return HttpResponse.empty()
        }
        if (verdict is PhoneSessions.Verdict.Ended) {
            // A phone that let go itself already knows: reading the status changes nothing, so it
            // gets one. Anything that could start, stop or change something stays refused.
            val readOnly = request.path == Connect.PATH_STATUS && verdict.reason == LinkEnd.DISCONNECTED_BY_PHONE
            return if (readOnly) status() else ended(verdict.reason)
        }
        return when (request.path) {
            Connect.PATH_STATUS -> status(carry = true, seen = request.query["seen"]?.toLongOrNull())
            Connect.PATH_CONTROL -> {
                val control = ControlRequest.fromJson(request.text) ?: return HttpResponse.text(400, "bad control request")
                renderer.control(control)
                status()
            }
            Connect.PATH_VOLUME -> {
                val volume = VolumeRequest.fromJson(request.text) ?: return HttpResponse.text(400, "bad volume request")
                renderer.setVolume(volume.volume)
                HttpResponse.empty()
            }
            else -> HttpResponse.text(404, "no such thing")
        }
    }

    /**
     * The Universal Queue's routes. They count as word from the phone (a held
     * request keeps the session alive), but don't start one: a phone may share
     * the queue without playing here. A session that has ended is refused, so a
     * late command from an old connection changes nothing. The long wait of
     * [Connect.PATH_QUEUE_SINCE] happens outside the lock, so it never holds up
     * play, pause or the status.
     */
    private fun queue(request: HttpRequest, token: String, phoneSession: String?): HttpResponse {
        val q = queue() ?: return HttpResponse.text(404, "no such thing")
        val verdict = synchronized(lock) { sessions.check(token, phoneSession, clock()) }
        if (verdict is PhoneSessions.Verdict.Ended) return ended(verdict.reason)
        return when (request.path) {
            Connect.PATH_QUEUE_COMMANDS -> q.commands(request.text)
            else -> {
                val from = request.query["from"]?.toLongOrNull() ?: -1
                val wait = request.query["wait"]?.toLongOrNull() ?: 0
                val answer = q.since(from, wait)
                // The phone was there the whole time the request was held.
                synchronized(lock) { sessions.check(token, phoneSession, clock()) }
                answer
            }
        }
    }

    private fun media(request: HttpRequest, token: String?): HttpResponse {
        pairing.phoneFor(token) ?: return HttpResponse.text(403, "not paired")
        val serve = media ?: return HttpResponse.text(404, "no such thing")
        // The path comes decoded.
        val id = request.path.removePrefix(Connect.PATH_MEDIA)
            .takeIf { it.isNotEmpty() && it.length <= MAX_MEDIA_ID } ?: return HttpResponse.text(400, "bad id")
        return when (val m = serve(id)) {
            is ServedMedia.Ready -> HttpResponse.ranged(m.source, request.header("Range"), m.contentType, request.header("If-Range"), request.header("If-None-Match"))
            is ServedMedia.Preparing -> HttpResponse(503, "text/plain; charset=utf-8", 0, mapOf("Retry-After" to m.retryAfterS.toString())) {}
            ServedMedia.Missing -> HttpResponse.text(404, "no such song")
        }
    }

    /** The phone link: what a phone playing by itself plays, and the presses here for it. */
    private fun link(request: HttpRequest, token: String): HttpResponse {
        val l = links ?: return HttpResponse.text(404, "no such thing")
        return when (request.path) {
            PhoneLinkPaths.PATH_STATE -> {
                if (request.method != "POST") return HttpResponse.text(405, "post it")
                val np = PhoneNowPlaying.fromJson(request.text) ?: return HttpResponse.text(400, "bad state")
                if (!filesReady(request, sequenceOf(np.library?.url, np.track?.artUrl))) {
                    return HttpResponse.text(503, "USB library port unavailable")
                }
                l.state(token, np)
                HttpResponse.empty()
            }
            PhoneLinkPaths.PATH_COMMANDS -> {
                val after = request.query["after"]?.toLongOrNull() ?: -1
                val wait = request.query["wait"]?.toLongOrNull() ?: 0
                HttpResponse.json(l.commands(token, after, wait).toJson())
            }
            PhoneLinkPaths.PATH_END -> {
                l.end(token)
                HttpResponse.empty()
            }
            else -> HttpResponse.text(404, "no such thing")
        }
    }

    /** "Send to phone": only the paired phone an offer is for sees it (the token comes in the header only). */
    private fun transfer(request: HttpRequest, token: String?): HttpResponse {
        pairing.phoneFor(token) ?: return HttpResponse.text(403, "not paired")
        val box = transfers ?: return HttpResponse.text(404, "no such thing")
        val paths = com.harmony.core.remote.transfer.TransferPaths
        val path = request.path
        fun ids(prefix: String) = path.removePrefix(prefix).split('/').filter { it.isNotEmpty() && it.length <= MAX_MEDIA_ID }
        return when {
            path == paths.OFFERS && request.method == "GET" -> HttpResponse.json(
                org.json.JSONObject().put("offers", org.json.JSONArray().apply { box.offersFor(token!!).forEach { put(it.toJson()) } }).toString(),
            )
            path.startsWith(paths.OFFER) && request.method == "GET" -> {
                val id = ids(paths.OFFER).singleOrNull() ?: return HttpResponse.text(400, "bad id")
                box.offer(token!!, id)?.let { HttpResponse.json(it.toJson().toString()) } ?: HttpResponse.text(404, "no such transfer")
            }
            path.startsWith(paths.FILE) && request.method == "GET" -> {
                val parts = ids(paths.FILE).takeIf { it.size == 2 } ?: return HttpResponse.text(400, "bad id")
                box.serve(token!!, parts[0], parts[1], request.header("Range"), request.header("If-Range"))
            }
            path.startsWith(paths.REPORT) && request.method == "POST" -> {
                val id = ids(paths.REPORT).singleOrNull() ?: return HttpResponse.text(400, "bad id")
                val reports = com.harmony.core.remote.transfer.ItemReport.listFromJson(request.text) ?: return HttpResponse.text(400, "bad report")
                box.report(token!!, id, reports)
            }
            else -> HttpResponse.text(404, "no such thing")
        }
    }

    /** About once a second: a phone silent for too long is let go. */
    fun tick() {
        synchronized(lock) {
            val lost = sessions.tick(clock())
            if (lost != null) renderer.disconnect(lost)
        }
        links?.tick()
    }

    /** Stop pressed on the computer: the session ends, and the phone is told when it next asks. */
    fun stopFromComputer() = synchronized(lock) {
        val phone = sessions.end(LinkEnd.STOPPED_ON_COMPUTER, clock())
        renderer.disconnect(phone)
    }

    /** The phone of [token] was forgotten: its session ends here too. */
    fun forgotten(token: String) {
        links?.forgotten(token)
        synchronized(lock) {
            val phone = sessions.endFor(token, LinkEnd.FORGOTTEN, clock()) ?: return@synchronized
            renderer.disconnect(phone)
        }
    }

    private fun ended(reason: LinkEnd) = HttpResponse.text(Connect.SESSION_ENDED, reason.name.lowercase())

    private companion object {
        const val MAX_SESSION_ID = 64
        const val LINK_PREFIX = "/link/"
        const val MAX_MEDIA_ID = 128
    }
}
