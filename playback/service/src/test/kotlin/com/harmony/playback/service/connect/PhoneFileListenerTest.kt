package com.harmony.playback.service.connect

import com.harmony.core.remote.Connect
import com.harmony.core.remote.FileRangeSource
import com.harmony.core.remote.HttpResponse
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PhoneFileListenerTest {
    private fun get(port: Int, path: String, range: String? = null): Pair<Int, ByteArray> {
        val connection = URL("http://127.0.0.1:$port/$path").openConnection() as HttpURLConnection
        connection.connectTimeout = 2_000
        connection.readTimeout = 2_000
        if (range != null) connection.setRequestProperty("Range", range)
        return try {
            val status = connection.responseCode
            status to if (status < 400) connection.inputStream.use { it.readBytes() } else byteArrayOf()
        } finally {
            connection.disconnect()
        }
    }

    @Test fun handoffKeepsTheForwardedPortAndPreventsAccessAcrossSessions() {
        val port = ServerSocket(0).use { it.localPort }
        val files = PhoneFileListener(port)
        val bytes = ByteArray(128 * 1024) { (it * 31).toByte() }
        val song = File.createTempFile("usb-song", ".wav").apply { writeBytes(bytes) }
        try {
            val link = files.open("link", "192.168.0.10") {
                if (it.path == "/library") HttpResponse.text(200, "library") else HttpResponse.text(404, "no")
            }
            val audio = files.open("connect", Connect.USB_HOST) {
                if (it.path == "/track") HttpResponse.ranged(FileRangeSource(song), it.header("Range"), "audio/wav")
                else HttpResponse.text(404, "no")
            }
            assertEquals(port, link)
            assertEquals(port, audio)
            assertEquals(403, get(port, "track").first)
            assertEquals(403, get(port, "track?t=wrong").first)
            assertEquals(404, get(port, "track?t=link").first)
            assertEquals(404, get(port, "library?t=connect").first)
            assertEquals(200, get(port, "library?t=link").first)
            assertArrayEquals(bytes, get(port, "track?t=connect").second)
            files.close("link")
            assertEquals(403, get(port, "library?t=link").first)
            val (status, seek) = get(port, "track?t=connect", "bytes=12345-45678")
            assertEquals(206, status)
            assertArrayEquals(bytes.copyOfRange(12345, 45679), seek)
            // Going back to the phone can overlap in the other order.
            files.open("return", Connect.USB_HOST) { HttpResponse.text(200, "linked") }
            files.close("connect")
            assertEquals(403, get(port, "track?t=connect").first)
            assertEquals(200, get(port, "library?t=return").first)
        } finally {
            listOf("link", "connect", "return").forEach(files::close)
            song.delete()
        }
        assertEquals(port, ServerSocket(port).use { it.localPort })
    }

    @Test fun wifiCanUseAnotherPortButUsbNeverAdvertisesAnUnreachableOne() {
        ServerSocket(0).use { occupied ->
            val files = PhoneFileListener(occupied.localPort)
            try {
                assertThrows(UsbFilesUnavailable::class.java) {
                    files.open("usb", Connect.USB_HOST) { HttpResponse.text(200, "no") }
                }
                val lanPort = files.open("wifi", "192.168.0.10") { HttpResponse.text(200, "ok") }
                assertNotEquals(occupied.localPort, lanPort)
                assertThrows(UsbFilesUnavailable::class.java) {
                    files.open("usb", Connect.USB_HOST) { HttpResponse.text(200, "no") }
                }
                assertEquals(403, get(lanPort, "track?t=usb").first)
                assertEquals(200, get(lanPort, "track?t=wifi").first)
            } finally {
                files.close("wifi")
                files.close("usb")
            }
        }
    }

    @Test fun cableUsesLoopbackForAudioEvenWithoutUdp() {
        assertEquals(Connect.USB_HOST, localAddressToward(Connect.USB_HOST))
    }
}
