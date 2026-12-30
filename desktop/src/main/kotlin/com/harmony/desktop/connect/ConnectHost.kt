package com.harmony.desktop.connect

import com.harmony.core.remote.Connect
import com.harmony.core.remote.ConnectReceiver
import com.harmony.core.remote.DiscoveryResponder
import com.harmony.core.remote.MiniHttpServer
import com.harmony.core.remote.Pairing
import com.harmony.core.remote.PcInfo
import com.harmony.core.remote.PhoneLink
import com.harmony.core.remote.PhoneSessions
import com.harmony.core.remote.RemoteRenderer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.logging.Logger

/** What the Connect screen shows. */
data class ConnectState(
    val running: Boolean = false,
    val code: String = "----",
    val port: Int = 0,
    val addresses: List<String> = emptyList(),
    /** token -> phone name. */
    val phones: Map<String, String> = emptyMap(),
    val error: String? = null,
)

/**
 * Makes this computer a Harmony Connect speaker: listens for phones on the
 * Wi-Fi (discovery), lets them pair with the code on screen, and hands what
 * they send to [renderer].
 *
 * [link] is the phone session as it really is: connected only once the
 * phone's requests arrive, "reconnecting" when they stop for a few seconds,
 * gone when they stay away (see [PhoneSessions]). One watch thread checks
 * that once a [tickMs] for as long as the host runs; nothing is started per
 * session, so nothing is left behind after one.
 */
class ConnectHost(
    private val pcId: String,
    private val pcName: () -> String,
    private val renderer: RemoteRenderer,
    initialPhones: Map<String, String>,
    private val savePhones: (Map<String, String>) -> Unit,
    private val httpPort: Int = Connect.HTTP_PORT,
    private val discoveryPort: Int = Connect.DISCOVERY_PORT,
    private val suspectAfterMs: Long = PhoneSessions.SUSPECT_AFTER_MS,
    private val lostAfterMs: Long = PhoneSessions.LOST_AFTER_MS,
    private val tickMs: Long = TICK_MS,
    private val retryMs: Long = RETRY_MS,
    private val log: (String) -> Unit = { LOG.info(it) },
    /** The shared queue (Universal Queue) when it is switched on; null while it is off. */
    private val queue: () -> com.harmony.core.remote.queue.QueueService? = { null },
    /** This computer's songs for paired phones (Universal Queue, stage 6); null: none. */
    private val media: ((String) -> com.harmony.core.remote.ServedMedia)? = null,
    /** "Send to phone": this computer's offers to paired phones; null: none. */
    private val transfers: com.harmony.core.remote.transfer.TransferOutbox? = null,
    /** The phone link: phones that play themselves show here and take presses from here; null: not offered. */
    private val links: com.harmony.core.remote.PhoneLinks? = null,
    private val prepareUsbPort: ((Int) -> Boolean)? = null,
) : AutoCloseable {
    private val _state = MutableStateFlow(ConnectState())
    val state: StateFlow<ConnectState> = _state.asStateFlow()

    private val _link = MutableStateFlow<PhoneLink>(PhoneLink.None)

    /** The phone session: none, connected, or reconnecting. Set from network threads; Compose reads it on its own. */
    val link: StateFlow<PhoneLink> = _link.asStateFlow()

    private val _routes = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** Paired phone (token) → true when its last request came over the USB cable (adb, from 127.0.0.1), false over Wi-Fi. */
    val usbRoutes: StateFlow<Map<String, Boolean>> = _routes.asStateFlow()

    /** Remembers which way a paired phone reached this computer: the cable (adb) or the network. */
    internal fun noteRoute(request: com.harmony.core.remote.HttpRequest) {
        val token = request.header(com.harmony.core.remote.Connect.TOKEN_HEADER) ?: return
        if (token !in pairing.phones) return
        val usb = request.from?.isLoopbackAddress == true
        if (_routes.value[token] != usb) _routes.update { it + (token to usb) }
    }

    @Volatile private var receiver: ConnectReceiver? = null
    private var watch: ScheduledExecutorService? = null

    private val pairing = Pairing(initialPhones, onCodeChanged = { refreshPairing() }) { phones ->
        savePhones(phones)
        refreshPairing()
    }

    private fun refreshPairing() {
        val code = pairing.code
        val phones = pairing.phones
        _state.update { it.copy(code = code, phones = phones) }
    }
    @Volatile private var server: MiniHttpServer? = null

    /** The port phones reach this computer on: [httpPort], or the free one taken when it was busy. */
    val boundPort: Int get() = server?.boundPort ?: httpPort
    @Volatile private var discovery: DiscoveryResponder? = null

    fun start() {
        if (server != null) return
        val receiver = ConnectReceiver(
            info = { PcInfo(pcId, pcName(), server?.boundPort ?: httpPort) },
            pairing = pairing,
            renderer = renderer,
            // Pairing publishes its own changes. Enumerating all Windows adapters in
            // a play request holds the session lock long enough to miss heartbeats.
            onLink = { _link.value = it },
            log = log,
            suspectAfterMs = suspectAfterMs,
            lostAfterMs = lostAfterMs,
            queue = queue,
            media = media,
            transfers = transfers,
            links = links,
            prepareUsbPort = prepareUsbPort,
        )
        this.receiver = receiver
        // The usual port, or any free one if something else has it; discovery tells phones which.
        val handle: (com.harmony.core.remote.HttpRequest) -> com.harmony.core.remote.HttpResponse = { request ->
            noteRoute(request)
            receiver.handle(request)
        }
        listen(handle)
        watch = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "harmony-connect-watch").apply { isDaemon = true } }.also {
            it.scheduleWithFixedDelay({ guarded("watch") { receiver.tick() } }, tickMs, tickMs, TimeUnit.MILLISECONDS)
            // What couldn't start (the network not up yet, a port just let go) is tried again.
            it.scheduleWithFixedDelay({ if (server == null || discovery == null) guarded("listen") { listen(handle) } }, retryMs, retryMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun guarded(what: String, block: () -> Unit) {
        runCatching(block).onFailure { log("connect $what failed: $it") }
    }

    /** Starts whichever of the server and the discovery isn't running, and says on screen what is missing. */
    @Synchronized
    private fun listen(handle: (com.harmony.core.remote.HttpRequest) -> com.harmony.core.remote.HttpResponse) {
        if (receiver == null) return
        if (server == null) {
            server = try {
                MiniHttpServer(httpPort, "connect", handler = handle).start()
            } catch (_: Exception) {
                runCatching { MiniHttpServer(0, "connect", handler = handle).start() }.getOrNull()
            }
        }
        if (discovery == null) {
            discovery = runCatching {
                DiscoveryResponder({ PcInfo(pcId, pcName(), server?.boundPort ?: httpPort) }, discoveryPort).start()
            }.onFailure { log("connect discovery couldn't start: ${it.message}") }.getOrNull()
        }
        refresh(error = when {
            server == null -> "Harmony couldn't listen for phones. Another program may be using the network port."
            discovery == null -> "Phones can't find this computer by themselves; type its address on the phone instead."
            else -> null
        })
    }

    fun forget(token: String) {
        receiver?.forgotten(token)
        pairing.forget(token)
    }

    fun forgetAll() {
        pairing.phones.keys.forEach { receiver?.forgotten(it) }
        pairing.forgetAll()
        refresh()
    }

    /**
     * Stop pressed on the computer: the phone's session ends here, and the
     * phone is told so the next time it asks (it then ends its side too).
     */
    fun stopPhone() {
        receiver?.stopFromComputer() ?: renderer.disconnect(null)
    }

    /** Re-read network addresses at startup and when opening Connect, away from playback. */
    fun refresh(error: String? = _state.value.error) {
        _state.value = ConnectState(
            running = server != null,
            code = pairing.code,
            port = server?.boundPort ?: 0,
            addresses = if (server != null) localAddresses() else emptyList(),
            phones = pairing.phones,
            error = error,
        )
    }

    @Synchronized
    override fun close() {
        watch?.shutdownNow()
        watch = null
        discovery?.close()
        server?.close()
        discovery = null
        server = null
        receiver = null
        _link.value = PhoneLink.None
        refresh()
    }

    private companion object {
        /** How often the watch looks: the "reconnecting" and "lost" moments are this precise. */
        const val TICK_MS = 1_000L
        /** How often a server or discovery that couldn't start is tried again. */
        const val RETRY_MS = 15_000L
        val LOG: Logger = Logger.getLogger("com.harmony.connect")
    }

    private fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
    }.getOrDefault(emptyList())
}
