package com.droiddeck.launcher.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SteamClientPrefetchTest {
    @Test fun estimatesOnlyNewTrafficAndDropsTheRateOnRollbackOrCompletion() {
        val meter = SteamClientPrefetch.Meter()
        fun at(done: Int, ms: Long) = meter.show(SteamClientPrefetch.Reading(done, 684), ms)
        assertEquals("300 / 684 MB", at(300, 200))
        assertEquals("301 / 684 MB", at(301, 4200))
        assertEquals("305 / 684 MB  ·  1.00 MB/s  ·  还需约 7 分钟", at(305, 5200))
        assertEquals("302 / 684 MB", at(302, 5500))
        assertEquals("684 / 684 MB", at(684, 20500))
    }

    @Test fun rejectsOverflowAndClampsAnOverfullFile() {
        assertNull(SteamClientPrefetch.parse("downloading Steam: pack, 1 of 99999999999999 MB"))
        assertEquals(100 to 2, SteamClientPrefetch.parse("downloading Steam: part, 4 of 2 MB"))
    }

    @Test fun readsPercentAndTotalFromTheInstallersStepLine() {
        val line = "== STEP 14:21:07 downloading Steam: bins_linuxarm64.zip (2/5), 120 of 480 MB"
        assertEquals(25 to 480, SteamClientPrefetch.parse(line))
    }

    @Test fun aRetryNoteDoesNotChangeTheReading() {
        val line = "== STEP 14:21:07 downloading Steam: x.zip (1/3), 10 of 40 MB - retrying in 5s"
        assertEquals(25 to 40, SteamClientPrefetch.parse(line))
    }

    @Test fun otherLinesAreIgnored() {
        assertNull(SteamClientPrefetch.parse("== STEP 14:21:07 the Steam client now follows steamdeck_stable"))
        assertNull(SteamClientPrefetch.parse("downloading Steam: x (1/1), 5 of 0 MB"))
    }
}
