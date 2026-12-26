package com.droiddeck.launcher.pico

import com.droiddeck.launcher.core.PhantomProcessStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class PicoChildProcessGuideTest {
    @Test fun nativeAndNotApplicableNeedNoSystemChange() {
        for (status in listOf(null, PhantomProcessStatus.UNCOUNTED, PhantomProcessStatus.NOT_APPLICABLE)) {
            assertEquals(PicoChildProcessAction.NONE, picoChildProcessAction(status, running = false))
        }
    }

    @Test fun onlyStatusesBlockedByTheLauncherOfferManualSetup() {
        for (status in listOf(PhantomProcessStatus.ENABLED, PhantomProcessStatus.UNSET, PhantomProcessStatus.UNREADABLE)) {
            assertEquals(PicoChildProcessAction.FIX, picoChildProcessAction(status, running = false))
        }
        assertEquals(PicoChildProcessAction.RESTORE, picoChildProcessAction(PhantomProcessStatus.DISABLED, running = false))
    }

    @Test fun noSystemChangeControlsWhileSessionIsRunning() {
        for (status in PhantomProcessStatus.entries) {
            assertEquals(PicoChildProcessAction.NONE, picoChildProcessAction(status, running = true))
        }
    }
}
