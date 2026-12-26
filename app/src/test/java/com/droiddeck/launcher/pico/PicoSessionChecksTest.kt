package com.droiddeck.launcher.pico

import com.droiddeck.launcher.pico.PicoSessionChecks.Picture
import org.junit.Assert.assertEquals
import org.junit.Test

class PicoSessionChecksTest {
    @Test fun singleBrightPointIsNotAFrame() {
        assertEquals(Picture.DARK, PicoSessionChecks.picture(960) { if (it == 10) -1 else 0 })
        assertEquals(Picture.DARK, PicoSessionChecks.picture(0) { error("no pixels") })
    }

    @Test fun separatesClearColorFromImage() {
        assertEquals(Picture.SOLID, PicoSessionChecks.picture(960) { 0xFFAABBCC.toInt() })
        assertEquals(Picture.VARIED, PicoSessionChecks.picture(960) { if (it % 2 == 0) 0 else -1 })
    }
}
