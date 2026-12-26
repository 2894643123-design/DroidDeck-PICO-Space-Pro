package com.droiddeck.launcher.pico

import org.junit.Assert.assertEquals
import org.junit.Test

class PicoSteamVrRefreshRateTest {
    @Test fun onlyLocalPreviewDefaultsTo72() {
        assertEquals(72, PicoSteamVrRefreshRate.defaultForVersion("0.1.11-session-performance-preview"))
        assertEquals(0, PicoSteamVrRefreshRate.defaultForVersion("0.1.11"))
    }

    @Test fun onlySupportedChoicesCanBeRequested() {
        assertEquals(0, PicoSteamVrRefreshRate.clean(0))
        assertEquals(72, PicoSteamVrRefreshRate.clean(72))
        assertEquals(90, PicoSteamVrRefreshRate.clean(90))
        assertEquals(0, PicoSteamVrRefreshRate.clean(36))
        assertEquals(0, PicoSteamVrRefreshRate.clean(120))
        assertEquals(0, PicoSteamVrRefreshRate.clean(-1))
    }
}
