package com.droiddeck.launcher.pico

import org.junit.Assert.assertEquals
import org.junit.Test

class PicoScreenGraceTest {
    private val grace = PicoScreenGrace()

    @Test fun onlyFiveMinutesFromFirstScreenOff() {
        assertEquals(300_000L, grace.remaining(50, true, true))
        assertEquals(290_000L, grace.remaining(10_050, true, true))
        assertEquals(1L, grace.remaining(300_049, true, true))
        assertEquals(0L, grace.remaining(300_050, true, true))
        assertEquals(0L, grace.remaining(700_000, true, true))
    }

    @Test fun powerOnAndNewSessionStartFresh() {
        assertEquals(300_000L, grace.remaining(0, true, true))
        assertEquals(0L, grace.remaining(30_000, false, true))
        assertEquals(300_000L, grace.remaining(30_500, true, true))
        grace.reset()
        assertEquals(300_000L, grace.remaining(60_000, true, true))
    }

    @Test fun ineligibleNeverDelaysOrRestartsTheCountdown() {
        assertEquals(0L, grace.remaining(0, true, false))
        assertEquals(270_000L, grace.remaining(30_000, true, true))
        assertEquals(0L, grace.remaining(60_000, true, false))
        assertEquals(0L, grace.remaining(300_000, true, true))
    }
}
