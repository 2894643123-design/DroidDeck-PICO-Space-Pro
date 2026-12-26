package com.droiddeck.launcher.pico

import org.junit.Assert.*
import org.junit.Test

class PicoVrChatFpsTest {
    @Test fun ownedSettingsAreReversible() {
        val low = PicoVrChatFps.command(36)
        val mid = PicoVrChatFps.command(45)
        assertTrue(low.contains("--fps=36"))
        assertTrue(low.contains("--no-vr"))
        assertTrue(low.contains("pgrep -x vrserver"))
        assertTrue(low.endsWith("%command%"))
        assertEquals(low, PicoVrChatFps.planned("", 36))
        assertEquals(mid, PicoVrChatFps.planned(low, 45))
        assertEquals("", PicoVrChatFps.planned(mid, 0))
        assertNull(PicoVrChatFps.planned("--custom-option", 36))
        assertNull(PicoVrChatFps.planned("--fps=60", 36))
        assertEquals(0, PicoVrChatFps.clean(99))
    }
}
