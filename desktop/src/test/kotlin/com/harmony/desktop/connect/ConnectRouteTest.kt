package com.harmony.desktop.connect

import com.harmony.core.remote.Connect
import com.harmony.core.remote.ControlRequest
import com.harmony.core.remote.HttpRequest
import com.harmony.core.remote.PlayRequest
import com.harmony.core.remote.RemoteRenderer
import com.harmony.core.remote.RemoteState
import com.harmony.core.remote.RemoteStatus
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The computer's Play on says which way each phone reaches it: the USB cable or the Wi-Fi. */
class ConnectRouteTest {
    private val renderer = object : RemoteRenderer {
        override fun play(request: PlayRequest) = Unit
        override fun control(request: ControlRequest) = Unit
        override fun setVolume(volume: Float) = Unit
        override fun status() = RemoteStatus(RemoteState.IDLE)
        override fun disconnect(phoneName: String?) = Unit
    }
    private val host = ConnectHost("pc", { "PC" }, renderer, mapOf("tok-1" to "Sony XQ-DE54"), {})

    private fun request(token: String?, from: String) = HttpRequest(
        "GET", Connect.PATH_STATUS, emptyMap(),
        token?.let { mapOf(Connect.TOKEN_HEADER.lowercase() to it) } ?: emptyMap(),
        ByteArray(0), InetAddress.getByName(from),
    )

    @Test
    fun aPhoneOnTheCableIsMarkedUsbAndOnTheWifiNot() {
        host.noteRoute(request("tok-1", "127.0.0.1"))
        assertEquals(mapOf("tok-1" to true), host.usbRoutes.value)
        host.noteRoute(request("tok-1", "192.168.1.20"))
        assertEquals(mapOf("tok-1" to false), host.usbRoutes.value)
    }

    @Test
    fun unpairedOrAnonymousRequestsAreNotRemembered() {
        host.noteRoute(request("someone-else", "127.0.0.1"))
        host.noteRoute(request(null, "127.0.0.1"))
        assertTrue(host.usbRoutes.value.isEmpty())
    }

    @Test
    fun theCablesModelIsMatchedToThePairedName() {
        assertTrue(UsbBridge.sameDevice("XQ DE54", "Sony XQ-DE54"))
        assertTrue(UsbBridge.sameDevice("Pixel 8", "Pixel 8"))
        assertFalse(UsbBridge.sameDevice("Pixel 8", "Sony XQ-DE54"))
        assertFalse("too short to tell apart", UsbBridge.sameDevice("A1", "Galaxy A15"))
    }
}
