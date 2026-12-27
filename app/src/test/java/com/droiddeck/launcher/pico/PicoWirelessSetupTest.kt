package com.droiddeck.launcher.pico

import com.droiddeck.launcher.pico.PicoWirelessSetup.State
import org.junit.Assert.*
import org.junit.Test

class PicoWirelessSetupTest {
    @Test fun alreadyOnDoesNotRequireAWritePermissionOrAnotherToggle() {
        assertEquals(State.ON, PicoWirelessSetup.state("1", true, true, false))
    }

    @Test fun directEnableRequiresDeveloperWifiAndPermission() {
        for (dev in listOf(false, true)) for (wifi in listOf(false, true)) for (grant in listOf(false, true)) {
            assertEquals(dev && wifi && grant, PicoWirelessSetup.state("0", dev, wifi, grant) == State.OFF)
            for (value in listOf(null, "unknown", "2", "")) {
                assertEquals(State.UNKNOWN, PicoWirelessSetup.state(value, dev, wifi, grant))
            }
        }
    }

    @Test fun allowDiscoveryOrExplicitDistinctLocalPorts() {
        assertTrue(PicoWirelessSetup.validEntry("", "", "001234", true, hasPairing = false))
        assertTrue(PicoWirelessSetup.validEntry("39001", "", "001234", true, hasPairing = false))
        assertTrue(PicoWirelessSetup.validEntry("", "39002", "001234", true, hasPairing = false))
        assertTrue(PicoWirelessSetup.validEntry("39001", "39002", "001234", true, hasPairing = false))
        assertTrue(PicoWirelessSetup.validEntry("", "", "", false, hasPairing = true))
        assertFalse(PicoWirelessSetup.validEntry("", "", "", false, hasPairing = false))
        assertFalse(PicoWirelessSetup.validEntry("39001", "", "", false, hasPairing = false))
        assertFalse(PicoWirelessSetup.validEntry("39001", "39001", "001234", true, hasPairing = false))
    }

    @Test fun refuseLegacyPortAddressTextAndMalformedCode() {
        for (port in listOf("0", "5555", "05555", "1.2.3", "-5", "65536", "000001", "1:20", " 1234")) {
            assertNull(PicoWirelessSetup.validPort(port))
            assertFalse(PicoWirelessSetup.validEntry(port, "", "", false, hasPairing = true))
            assertFalse(PicoWirelessSetup.validEntry("", port, "123456", true, hasPairing = false))
        }
        for (code in listOf("", "abc123", "12345", "1234567", "０１２３４５")) {
            assertFalse(PicoWirelessSetup.validEntry("", "", code, true, hasPairing = false))
        }
    }
}
