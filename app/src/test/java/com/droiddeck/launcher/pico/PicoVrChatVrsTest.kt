package com.droiddeck.launcher.pico

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class PicoVrChatVrsTest {
    @Test fun diagnosticSwitchesIsolateShadingFromTrackingAndOtherOutputs() {
        for (granted in listOf(false, true)) {
            assertEquals(0, PicoVrChatVrs.Trial.OFF.flags(granted))
            assertEquals(4096, PicoVrChatVrs.Trial.FIXED.flags(granted))
            assertEquals(if (granted) 12288 else 0, PicoVrChatVrs.Trial.GAZE.flags(granted))
        }
    }

    @Test fun enabledByDefaultAndDoesNotSubstituteFixedForRevokedEyeAccess() {
        assertTrue(PicoVrChatVrs.DEFAULT_ENABLED)
        for (permission in listOf(false, true)) {
            assertEquals(0, PicoVrChatVrs.selection(false, true, permission))
            assertEquals(4096, PicoVrChatVrs.selection(true, false, permission))
        }
        assertEquals(0, PicoVrChatVrs.selection(true, true, false))
        val eye = PicoVrChatVrs.selection(true, true, true)
        assertEquals(4096 or 8192, eye)
        assertEquals(0, eye and (PicoFeatures.SEND_GAZE or PicoFeatures.SEND_FACE or
            PicoFeatures.STEAMVR_EYE or PicoFeatures.LOCAL_VRS_EYE or PicoFeatures.FOVEATE))
    }

    @Test fun markerContainsNoTrackingOrProfileDataAndIsRemovedBeforeDisabledSession() {
        val root = Files.createTempDirectory("test-vrc-vrs").toFile()
        val marker = File(root, PicoVrChatVrs.SIGNAL)
        try {
            assertTrue(PicoVrChatVrs.publish(root, 0))
            assertFalse(marker.exists())
            assertTrue(PicoVrChatVrs.publish(root, 4096 or 8192))
            assertEquals("1\n", marker.readText())
            assertTrue(PicoVrChatVrs.publish(root, PicoFeatures.FOVEATE))
            assertFalse(marker.exists())
        } finally {
            marker.delete()
            root.delete()
        }
    }
}
