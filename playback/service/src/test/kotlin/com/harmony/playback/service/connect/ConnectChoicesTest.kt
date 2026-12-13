package com.harmony.playback.service.connect

import com.harmony.core.remote.PcInfo
import com.harmony.domain.playback.ConnectComputer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectChoicesTest {
    private val desk = ConnectComputer("pc1", "Desk", "192.168.1.5", 47800, paired = true, nearby = false)
    private val overUsb = PcInfo("pc1", "Desk", 47800, host = "127.0.0.1")
    private val overWifi = PcInfo("pc1", "Desk", 47800, host = "192.168.1.5")

    @Test
    fun aComputerOnTheCableAndTheWifiIsTwoChoicesCableFirst() {
        val rows = ConnectChoices.of(listOf(desk), listOf(overWifi, overUsb))
        assertEquals(listOf("127.0.0.1", "192.168.1.5"), rows.map { it.host })
        assertTrue(rows.all { it.paired && it.nearby && it.id == "pc1" })
    }

    @Test
    fun onlyTheCableIsOneChoice() {
        val rows = ConnectChoices.of(listOf(desk), listOf(overUsb))
        assertEquals(listOf("127.0.0.1"), rows.map { it.host })
    }

    @Test
    fun aPairedComputerThatDidNotAnswerStaysOnceNotNearby() {
        val rows = ConnectChoices.of(listOf(desk), emptyList())
        assertEquals(1, rows.size)
        assertFalse(rows.single().nearby)
    }

    @Test
    fun anUnpairedComputerIsListedOnEveryRouteItAnswered() {
        val rows = ConnectChoices.of(emptyList(), listOf(overUsb, overWifi))
        assertEquals(2, rows.size)
        assertTrue(rows.none { it.paired })
    }
}
