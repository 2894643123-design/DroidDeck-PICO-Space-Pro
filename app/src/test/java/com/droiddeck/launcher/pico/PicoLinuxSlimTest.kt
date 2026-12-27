package com.droiddeck.launcher.pico

import org.junit.Assert.assertEquals
import org.junit.Test

class PicoLinuxSlimTest {
    @Test fun onlyImplicitHiddenPicoHudSkipsMangoApp() {
        assertEquals(false, PicoLinuxSlim.useMangoApp(true, null, false))
        assertEquals(true, PicoLinuxSlim.useMangoApp(true, null, true))
        assertEquals(true, PicoLinuxSlim.useMangoApp(false, null, false))
        for (pico in listOf(true, false)) for (enabled in listOf(true, false)) {
            assertEquals(enabled, PicoLinuxSlim.useMangoApp(pico, enabled, !enabled))
        }
    }

    private val managed = "DD_PICO_MANAGED_BUS=1"

    @Test fun onlyPicoSteamManagesTheEarlySessionProcesses() {
        assertEquals(listOf(managed), PicoLinuxSlim.environment(true,true,false,false))
        assertEquals(emptyList<String>(), PicoLinuxSlim.environment(false,true,true,true))
        assertEquals(emptyList<String>(), PicoLinuxSlim.environment(true,false,true,true))
    }

    @Test fun keepMonitorOnlyForSpaceProWithDashboardHidden() {
        assertEquals(listOf(managed, "DD_PICO_SLIM_VR=1", "DD_PICO_KEEP_VR_MONITOR=1"),
            PicoLinuxSlim.environment(true,true,false,false,slimVr = true,spacePro = true))
        assertEquals(listOf(managed), PicoLinuxSlim.environment(true,true,false,false,spacePro = true))
        assertEquals(emptyList<String>(), PicoLinuxSlim.environment(true,false,false,false,true,true))
        assertEquals(emptyList<String>(), PicoLinuxSlim.environment(false,true,false,false,true,true))
    }

    @Test fun picoSteamOptionsAreIndependent() {
        assertEquals(emptyList<String>(), PicoLinuxSlim.environment(true,false,false,false,true))
        assertEquals(emptyList<String>(), PicoLinuxSlim.environment(false,true,false,false,true))
        assertEquals(listOf(managed, "DD_PICO_SLIM_VR=1"), PicoLinuxSlim.environment(true,true,false,false,true))
        assertEquals(listOf(managed, "DD_XWAYLAND_COUNT=1"), PicoLinuxSlim.environment(true,true,true,false))
        assertEquals(listOf(managed, "DD_PICO_NO_STEAM_VIDEO_CAPTURE=1"), PicoLinuxSlim.environment(true,true,false,true))
        assertEquals(3, PicoLinuxSlim.environment(true,true,true,true).size)
    }
}
