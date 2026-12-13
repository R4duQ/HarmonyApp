package com.harmony.core.remote

import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/**
 * The computer's side of discovery: answers every [Connect.DISCOVER_MESSAGE]
 * with its [PcInfo], straight back to whoever asked.
 */
class DiscoveryResponder(
    private val info: () -> PcInfo,
    private val listenPort: Int = Connect.DISCOVERY_PORT,
) : Closeable {
    @Volatile private var socket: DatagramSocket? = null

    @Synchronized
    fun start(): DiscoveryResponder {
        if (socket != null) return this
        val s = DatagramSocket(null).apply {
            reuseAddress = true
            broadcast = true
            bind(InetSocketAddress(listenPort))
        }
        socket = s
        Thread({
            val buf = ByteArray(512)
            try {
                while (!s.isClosed) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        s.receive(packet)
                    } catch (_: Exception) {
                        if (s.isClosed) break
                        try {
                            Thread.sleep(100)
                        } catch (_: InterruptedException) {
                            break
                        }
                        continue
                    }
                    val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8).trim()
                    if (text != Connect.DISCOVER_MESSAGE) continue
                    val reply = runCatching { info().toJson().toByteArray(Charsets.UTF_8) }.getOrNull() ?: continue
                    runCatching { s.send(DatagramPacket(reply, reply.size, packet.address, packet.port)) }
                }
            } finally {
                runCatching { s.close() }
                synchronized(this) {
                    if (socket === s) socket = null
                }
            }
        }, "harmony-discovery").apply { isDaemon = true }.start()
        return this
    }

    @Synchronized
    override fun close() {
        runCatching { socket?.close() }
        socket = null
    }
}

/** The phone's side of discovery. */
object Discovery {
    private const val USB_KEY = "usb:"

    /**
     * Asks every Harmony computer on the network to answer, and collects the
     * answers for [timeoutMs]. Each computer appears once, with the address
     * it answered from.
     */
    fun find(
        timeoutMs: Int = 1_500,
        targets: List<InetAddress>? = null,
        port: Int = Connect.DISCOVERY_PORT,
        usbPort: Int? = Connect.HTTP_PORT,
    ): List<PcInfo> {
        val found = LinkedHashMap<String, PcInfo>()
        // A computer on the USB cable comes first: it is the steadier way, and it answers
        // over TCP (adb reverse carries no UDP), so it is asked directly rather than broadcast to.
        // It is its own entry: the same computer on the cable and on the Wi-Fi is two choices.
        usbPort?.let(::overUsb)?.let { found[USB_KEY + it.id] = it }
        // A missing network, a denied broadcast or a disappearing Wi-Fi interface must
        // never discard a computer that already answered through the cable.
        try {
            val addresses = targets ?: broadcastAddresses()
            if (addresses.isNotEmpty() && timeoutMs > 0) findOnLan(addresses, port, timeoutMs, found)
        } catch (_: IOException) {
            // Return whatever answered before the interface went away.
        } catch (_: SecurityException) {
            // Android can restrict local network discovery independently of USB.
        }
        return found.values.toList()
    }

    private fun findOnLan(targets: List<InetAddress>, port: Int, timeoutMs: Int, found: MutableMap<String, PcInfo>) {
        DatagramSocket().use { s ->
            s.broadcast = true
            val ask = Connect.DISCOVER_MESSAGE.toByteArray(Charsets.UTF_8)
            for (target in targets) runCatching { s.send(DatagramPacket(ask, ask.size, target, port)) }
            val deadlineNs = System.nanoTime() + timeoutMs.toLong() * 1_000_000L
            val buf = ByteArray(1024)
            while (true) {
                val leftNs = deadlineNs - System.nanoTime()
                if (leftNs <= 0L) break
                val leftMs = ((leftNs + 999_999L) / 1_000_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
                s.soTimeout = leftMs
                val packet = DatagramPacket(buf, buf.size)
                try {
                    s.receive(packet)
                } catch (_: SocketTimeoutException) {
                    break
                }
                val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                val host = packet.address.hostAddress ?: continue
                PcInfo.fromJson(text, host)?.let { found.putIfAbsent(it.id, it) }
            }
        }
    }

    /**
     * The computer on the USB cable, or null: with USB debugging on, the Harmony computer
     * maps this phone's [port] on [Connect.USB_HOST] to itself (`adb reverse`). It is
     * reached at that address and port, whatever port it uses on its own side.
     */
    fun overUsb(port: Int = Connect.HTTP_PORT, timeoutMs: Int = 1_200): PcInfo? = runCatching {
        ConnectClient(Connect.USB_HOST, port, timeoutMs = timeoutMs).info().copy(host = Connect.USB_HOST, port = port)
    }.getOrNull()

    /** The network's broadcast address on every interface that's up, plus the all-ones address. */
    fun broadcastAddresses(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses }
                .filter { it.address is Inet4Address }
                .mapNotNullTo(out) { it.broadcast }
        }
        out += InetAddress.getByName("255.255.255.255")
        return out.toList()
    }
}
