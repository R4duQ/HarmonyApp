package com.harmony.playback.service.connect

import com.harmony.core.remote.Connect
import com.harmony.core.remote.HttpRequest
import com.harmony.core.remote.HttpResponse
import com.harmony.core.remote.MiniHttpServer
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/** Only this phone port is forwarded by the computer. A random port cannot work over USB. */
internal class UsbFilesUnavailable(cause: IOException? = null) : IOException(
    "The phone's USB audio port is busy. Close other copies of Harmony and reconnect the cable.",
    cause,
)

/**
 * Phone Link is still serving artwork when Connect prepares the first song. Keep one
 * listener across that overlap, with separate secrets and resources for each owner.
 */
internal class PhoneFileListener(private val fixedPort: Int = Connect.PHONE_FILES_PORT) {
    private val routes = ConcurrentHashMap<String, (HttpRequest) -> HttpResponse>()
    private var server: MiniHttpServer? = null

    @Synchronized
    fun open(secret: String, host: String, handler: (HttpRequest) -> HttpResponse): Int {
        val usb = host == Connect.USB_HOST
        val active = server ?: try {
            MiniHttpServer(fixedPort, "connect-files", ::route).start()
        } catch (e: IOException) {
            if (usb) throw UsbFilesUnavailable(e)
            MiniHttpServer(0, "connect-files", ::route).start()
        }
        if (usb && active.boundPort != fixedPort) throw UsbFilesUnavailable()
        server = active
        routes[secret] = handler
        return active.boundPort
    }

    @Synchronized
    fun close(secret: String) {
        routes.remove(secret)
        if (routes.isEmpty()) {
            server?.close()
            server = null
        }
    }

    private fun route(request: HttpRequest): HttpResponse {
        val handler = request.query["t"]?.let(routes::get) ?: return HttpResponse.text(403, "no")
        return handler(request)
    }
}

/** adb forward always listens on the computer's loopback, including when Wi-Fi is off. */
internal fun localAddressToward(host: String): String {
    if (host == Connect.USB_HOST) return Connect.USB_HOST
    return DatagramSocket().use { socket ->
        socket.connect(InetAddress.getByName(host), Connect.HTTP_PORT)
        socket.localAddress?.hostAddress?.takeIf { it != "0.0.0.0" && it != "::" }
            ?: throw IOException("no route to $host")
    }
}
