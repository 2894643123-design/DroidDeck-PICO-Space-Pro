package com.droiddeck.launcher.pico

import org.junit.Assert.assertEquals
import org.junit.Test

class PicoSteamVrRenderTargetTest {
    @Test fun focusRangePresetsRejectUnsupportedValues() {
        assertEquals(0, PicoSteamVrRenderTarget.focusRange(-1))
        assertEquals(0, PicoSteamVrRenderTarget.focusRange(0))
        assertEquals(1, PicoSteamVrRenderTarget.focusRange(1))
        assertEquals(2, PicoSteamVrRenderTarget.focusRange(2))
        assertEquals(0, PicoSteamVrRenderTarget.focusRange(3))
    }

    @Test fun peripheralFactorsAndAggressiveDefaultAreBounded() {
        assertEquals(3, PicoSteamVrRenderTarget.PERIPHERY_DEFAULT)
        assertEquals(2, PicoSteamVrRenderTarget.peripheral(2))
        assertEquals(3, PicoSteamVrRenderTarget.peripheral(3))
        assertEquals(4, PicoSteamVrRenderTarget.peripheral(4))
        assertEquals(3, PicoSteamVrRenderTarget.peripheral(0))
        assertEquals(3, PicoSteamVrRenderTarget.peripheral(99))
    }

    @Test fun lightOutputOnlyChangesAnExplicitSpaceProSession() {
        val target = PicoSteamVrRenderTarget
        assertEquals(target.LIGHT, target.forSession(target.LIGHT, "B3110", false))
        assertEquals(target.LOW, target.forSession(target.LIGHT, "another PICO", false))
        assertEquals(target.LOW, target.forSession(target.LIGHT, "B3110", true))
        assertEquals(target.REDUCED, target.forSession(target.REDUCED, "B3110", false))
        assertEquals("light-1280x1200\n", target.token(target.LIGHT))
    }

    @Test fun nativeIsExplicitAndUnsupportedChoiceReturnsReducedDefault() {
        assertEquals("1920x1800\n", PicoSteamVrRenderTarget.token(PicoSteamVrRenderTarget.REDUCED))
        assertEquals("native\n", PicoSteamVrRenderTarget.token(PicoSteamVrRenderTarget.NATIVE))
        assertEquals("1600x1500\n", PicoSteamVrRenderTarget.token(PicoSteamVrRenderTarget.PERFORMANCE))
        assertEquals("1280x1200\n", PicoSteamVrRenderTarget.token(PicoSteamVrRenderTarget.LOW))
        assertEquals(3, PicoSteamVrRenderTarget.LOW)
        assertEquals(0, PicoSteamVrRenderTarget.REDUCED)
        assertEquals(1, PicoSteamVrRenderTarget.NATIVE)
        assertEquals(2, PicoSteamVrRenderTarget.PERFORMANCE)
        assertEquals("1920x1800\n", PicoSteamVrRenderTarget.token(99))
    }
}
