package com.harmony.desktop.connect

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbBridgeTest {
    private val listing = """
        * daemon not running; starting now at tcp:5037
        * daemon started successfully
        List of devices attached
        QV7706H9KB             device usb:1-4 product:XQ-DE54_EEA model:XQ_DE54 device:XQ-DE54 transport_id:1
        R58N12ABCD             unauthorized usb:1-2 transport_id:2
        emulator-5554          offline transport_id:3
    """.trimIndent()

    @Test
    fun readyUnauthorizedAndOfflinePhonesAreToldApart() {
        val phones = UsbBridge.parseDevices(listing)
        assertEquals(listOf("QV7706H9KB", "R58N12ABCD"), phones.map { it.serial })
        assertEquals("XQ DE54", phones[0].model)
        assertTrue(phones[0].ready)
        assertFalse("a phone that did not allow debugging yet is not bridged", phones[1].ready)
    }

    private class FakeAdb(var listing: String) {
        val calls = mutableListOf<List<String>>()
        fun run(command: List<String>): String? {
            calls += command
            return if (command.contains("devices")) listing else ""
        }
        val bridges get() = calls.filter { "reverse" in it || "forward" in it }
    }

    @Test
    fun aReadyPhoneIsBridgedBothWaysOnce() {
        val adb = FakeAdb(listing)
        val bridge = UsbBridge(httpPort = { 47800 }, adb = "adb", run = adb::run, log = {})
        bridge.tick()
        assertEquals(
            listOf(
                listOf("adb", "-s", "QV7706H9KB", "reverse", "tcp:47800", "tcp:47800"),
                listOf("adb", "-s", "QV7706H9KB", "forward", "tcp:47802", "tcp:47802"),
            ),
            adb.bridges,
        )
        bridge.tick()
        assertEquals("a bridged phone is not bridged again every few seconds", 2, adb.bridges.size)
        assertEquals(2, bridge.phones.value.size)
    }

    @Test
    fun aPhonePluggedInAgainIsBridgedAgain() {
        val adb = FakeAdb(listing)
        val bridge = UsbBridge(httpPort = { 47800 }, adb = "adb", run = adb::run, log = {})
        bridge.tick()
        adb.listing = "List of devices attached\n"
        bridge.tick()
        assertTrue(bridge.phones.value.isEmpty())
        adb.listing = listing
        bridge.tick()
        assertEquals("unplugging drops adb's mappings, so they are made again", 4, adb.bridges.size)
    }

    @Test
    fun theComputersOwnPortIsWhatThePhonesPortMapsTo() {
        val adb = FakeAdb(listing)
        var port = 47800
        val bridge = UsbBridge(httpPort = { port }, adb = "adb", run = adb::run, log = {})
        bridge.tick()
        port = 51234 // the server came back on another port
        bridge.tick()
        assertEquals(listOf("adb", "-s", "QV7706H9KB", "reverse", "tcp:47800", "tcp:51234"), adb.bridges[2])
    }

    @Test
    fun aFailedMappingIsTriedAgainNextTime() {
        var fail = true
        val calls = mutableListOf<List<String>>()
        val bridge = UsbBridge(httpPort = { 47800 }, adb = "adb", run = { command ->
            calls += command
            when {
                command.contains("devices") -> listing
                fail -> null
                else -> ""
            }
        }, log = {})
        bridge.tick()
        fail = false
        bridge.tick()
        assertEquals(2, calls.count { "reverse" in it })
    }

    @Test
    fun withoutAdbThereIsNoUsb() {
        assertFalse(UsbBridge(httpPort = { 47800 }, adb = null).available)
        val empty = Files.createTempDirectory("noadb").toFile()
        assertNull(UsbBridge.findAdb(env = { null }, resources = empty.path))
        val exe = File(empty, if (System.getProperty("os.name").lowercase().contains("win")) "adb.exe" else "adb").apply { writeText("") }
        assertEquals(exe.absolutePath, UsbBridge.findAdb(env = { null }, resources = empty.path))
        empty.deleteRecursively()
    }
}
