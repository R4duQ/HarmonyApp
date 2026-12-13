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

    @Test
    fun onlyPhysicalUsbDevicesAreUsedEvenWhenWindowsOmitsUsbField() {
        val lines = """
            emulator-5554 device transport_id:2
            192.0.2.1:5555 device transport_id:3
            adb-random-id._adb-tls-connect._tcp device transport_id:4
            usb-phone device model:XQ_DE54 transport_id:5
        """.trimIndent()
        assertEquals(listOf("usb-phone"), UsbBridge.parseDevices(lines).map { it.serial })
    }

    private class FakeAdb(var listing: String) {
        val writes = mutableListOf<List<String>>()
        val forwards = mutableMapOf<String, Pair<String, String>>()
        var reverse: String? = null
        var failForward = false
        var noAdb = false
        var sockets = "tcp6 0 0 [::]:37133 [::]:* LISTEN 10123 8898093"
        var packages = "package:com.harmony.app uid:10123\n"
        fun run(command: List<String>): String? {
            if (noAdb) return null
            return when {
                "devices" in command -> listing
                "forward" in command && "--list" in command ->
                    forwards.entries.joinToString("\n") { (local, value) -> "${value.first} $local ${value.second}" }
                "reverse" in command && "--list" in command -> reverse?.let { "UsbFfs tcp:47800 $it\n" } ?: ""
                "shell" in command && command.last().startsWith("cmd package") -> packages
                "shell" in command && command.last().startsWith("toybox netstat") -> sockets
                else -> {
                    writes += command
                    when {
                        "reverse" in command -> reverse = command.last()
                        "--remove" in command -> forwards.remove(command.last())
                        "forward" in command -> {
                            if (failForward) return null
                            val local = command[command.lastIndex - 1]
                            if ("--no-rebind" in command && local in forwards) return null
                            forwards[local] = command[2] to command.last()
                        }
                        else -> error("Unexpected command $command")
                    }
                    ""
                }
            }
        }
        fun bridge(httpPort: () -> Int = { 47800 }) =
            UsbBridge(httpPort, adb = "adb", run = ::run, log = {})
    }

    @Test fun checkBothDirectionsWithoutRebindingOnEveryTick() {
        val adb = FakeAdb(listing)
        val bridge = adb.bridge()
        bridge.tick()
        assertEquals(
            listOf(
                listOf("adb", "-s", "QV7706H9KB", "forward", "--no-rebind", "tcp:47802", "tcp:47802"),
                listOf("adb", "-s", "QV7706H9KB", "reverse", "--no-rebind", "tcp:47800", "tcp:47800"),
            ), adb.writes,
        )
        bridge.tick()
        assertEquals(2, adb.writes.size)
        assertTrue(bridge.phones.value.first().connected)
        assertFalse(bridge.phones.value.last().connected)
    }

    @Test fun detectsReplugBetweenPollsAndDisappearingAdb() {
        val adb = FakeAdb(listing)
        val bridge = adb.bridge()
        bridge.tick()
        adb.forwards.clear()
        adb.reverse = null
        bridge.tick()
        assertEquals(4, adb.writes.size)
        adb.noAdb = true
        bridge.tick()
        assertTrue(bridge.phones.value.isEmpty())
        adb.noAdb = false
        adb.listing = "List of devices attached\n"
        bridge.tick()
        assertTrue(bridge.phones.value.isEmpty())
    }

    @Test fun portChangeOnlyUpdatesOurOwnReverse() {
        val adb = FakeAdb(listing)
        var port = 47800
        val bridge = adb.bridge { port }
        bridge.tick()
        port = 51234
        bridge.tick()
        assertEquals("tcp:51234", adb.reverse)
        assertEquals(3, adb.writes.size)
        adb.reverse = "tcp:61234"
        bridge.tick()
        assertFalse(bridge.phones.value.first().connected)
        assertEquals("tcp:61234", adb.reverse)
    }

    @Test fun aFailedMappingIsRetriedAndThePhoneIsNotShownAsConnected() {
        val adb = FakeAdb(listing)
        val bridge = adb.bridge()
        adb.failForward = true
        bridge.tick()
        assertFalse(bridge.phones.value.any { it.connected })
        adb.failForward = false
        bridge.tick()
        assertTrue(bridge.phones.value.first().connected)
    }

    @Test fun secondPhoneDoesNotStealTheFirstPhonesAudio() {
        val adb = FakeAdb("second device model:Two\n$listing")
        adb.forwards["tcp:47802"] = "QV7706H9KB" to "tcp:47802"
        val bridge = adb.bridge()
        bridge.tick()
        assertEquals("QV7706H9KB", bridge.phones.value.single { it.connected }.serial)
        assertFalse(adb.writes.any { "second" in it })
    }

    @Test fun build217UsesItsRealAudioPortAndCleansUpOnlyThatRoute() {
        val adb = FakeAdb(listing)
        val bridge = adb.bridge()
        bridge.tick()
        assertTrue(bridge.prepareFiles(37133))
        assertTrue(bridge.prepareFiles(37133))
        assertEquals(3, adb.writes.size)
        assertEquals("QV7706H9KB" to "tcp:37133", adb.forwards["tcp:37133"])
        assertTrue(bridge.phones.value.first().compatibility)
        adb.sockets = "tcp6 0 0 [::]:37133 [::]:* LISTEN u0_a123 8898093"
        bridge.tick()
        assertTrue("Android user names also identify the package", "tcp:37133" in adb.forwards)
        adb.sockets = ""
        bridge.tick()
        assertEquals(setOf("tcp:47802"), adb.forwards.keys)
        assertFalse(bridge.phones.value.first().compatibility)
        adb.sockets = "tcp 0 0 0.0.0.0:41001 0.0.0.0:* LISTEN 10123 999"
        assertTrue(bridge.prepareFiles(41001))
        bridge.close()
        assertEquals(setOf("tcp:47802"), adb.forwards.keys)
        assertEquals("tcp:47800", adb.reverse)
    }

    @Test fun neverForwardsAnotherAppsSocketOrClobbersSomeoneElsesMapping() {
        val adb = FakeAdb(listing)
        val bridge = adb.bridge()
        bridge.tick()
        assertFalse(bridge.prepareFiles(80))
        assertFalse(bridge.prepareFiles(47800))
        assertFalse(bridge.prepareFiles(38134))
        adb.packages = "package:com.harmony.app.other uid:10123"
        assertFalse(bridge.prepareFiles(37133))
        adb.packages = "package:com.harmony.app uid:10124"
        assertFalse(bridge.prepareFiles(37133))
        adb.packages = "package:com.harmony.app uid:10123"
        adb.forwards["tcp:37133"] = "other" to "tcp:37133"
        assertFalse(bridge.prepareFiles(37133))
        adb.forwards["tcp:37133"] = "QV7706H9KB" to "tcp:37133"
        assertTrue(bridge.prepareFiles(37133))
        bridge.close()
        assertEquals("QV7706H9KB" to "tcp:37133", adb.forwards["tcp:37133"])
        assertEquals(2, adb.writes.size)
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
