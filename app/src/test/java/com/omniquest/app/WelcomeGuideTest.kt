package com.omniquest.app

import com.omniquest.app.phonecast.DiscoveredPhoneDevice
import com.omniquest.app.phonecast.connectionFor
import org.junit.Assert.*
import org.junit.Test

class WelcomeGuideTest {
    @Test fun restoresTheCurrentPageUntilCompleted() {
        assertEquals(WelcomePage.Welcome, restoreGuide(null))
        assertEquals(WelcomePage.Welcome, restoreGuide("unsupported"))
        WelcomePage.entries.forEach { assertEquals(it, restoreGuide(it.name)) }
        assertNull(restoreGuide("complete"))
    }

    @Test fun pairingNeedsASeparateConnectionPortForTheSelectedPhone() {
        val pairing = DiscoveredPhoneDevice("adb", "phone", 30001, true)
        val connection = pairing.copy(port = 30002, isPairingService = false)
        val initial = listOf(pairing, connection.copy(host = "other"), connection.copy(port = pairing.port))
        assertNull(initial.connectionFor("phone", pairing.port))
        assertEquals(connection, (initial + connection).connectionFor("phone", pairing.port))
        assertEquals(connection, listOf(connection).connectionFor("phone", null))
    }

    @Test fun onlySixAsciiDigitsStartPairing() {
        assertEquals("001234", pairingCode("001234"))
        listOf("", "12345", "1234567", "1234a6", "１２３４５６", " 12345").forEach {
            assertNull(pairingCode(it))
        }
    }
}
