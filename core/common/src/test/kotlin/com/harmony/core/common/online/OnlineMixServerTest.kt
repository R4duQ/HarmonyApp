package com.harmony.core.common.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class OnlineMixServerTest {
    private val pin = "1234567890abcdef".repeat(4)
    private val secret = "deadbeef".repeat(4)
    private fun code(address: String) = "$address/$pin/$secret"

    @Test fun onlyPrivateIPv4EndpointsAndCompleteCodesAreAccepted() {
        for (host in listOf("127.0.0.1", "10.0.12.3", "172.16.0.2", "172.31.0.1", "192.168.3.101")) {
            assertNotNull(OnlineMixServer.parse(" " + code("$host:8765") + "\n"))
        }
        for (address in listOf(
            "example.org:8765", "192.168.0.1@8.8.8.8:1", "127.1:123", "127.0.0.1:0", "127.0.0.1:65536",
            "172.15.0.1:8765", "172.32.0.1:8765", "172.16.0.300:1234", "0.0.0.0:1", "8.8.8.8:53",
            "192.168.001.001:8765", "http://192.168.0.1:8765", "10.0.0.1:8765/extra",
        )) assertNull(address, OnlineMixServer.parse(code(address)))
        val valid = code("127.0.0.1:8765")
        assertNull(OnlineMixServer.parse(valid.dropLast(1)))
        assertNull(OnlineMixServer.parse(valid + "g"))
        assertNull(OnlineMixServer.parse(valid + "\r\nHost: example.org"))
    }

    @Test fun connectionsDoNotRedirectAndSecretsNeverAppearInAddresses() {
        val server = OnlineMixServer.parse(code("192.168.0.7:8765"))!!
        assertEquals("192.168.0.7:8765", server.toString())
        assertEquals(pin.take(16), server.cacheId)
        assertNotEquals(server.cacheId, OnlineMixServer.parse(server.code.replace(pin, "0".repeat(64)))!!.cacheId)
        assertThrows(IllegalArgumentException::class.java) { server.open("//example.org/test") }
        val connection = server.open("/v1/status")
        assertEquals("https://192.168.0.7:8765/v1/status", connection.url.toString())
        assertFalse(connection.instanceFollowRedirects)
        assertFalse(connection.useCaches)
        connection.disconnect()
    }
}
