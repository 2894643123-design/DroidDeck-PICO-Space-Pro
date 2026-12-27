package com.droiddeck.launcher.pico

import org.junit.Assert.*
import org.junit.Test

class PicoChildLimitTest {
    private class Device {
        var override = "null"
        var effective = "32"
        var monitor = "null"
        var property = ""
        var journal: String? = null
        var canStore = true
        var connected = true
        var crashAfterSet = false
        var failSet = false
        var stale = 0
        var delay = 0
        val writes = mutableListOf<String>()
        var beforeWrite = {}
        private fun shell(command: String): String {
            check(connected)
            return when (command) {
                PicoChildLimit.READ -> override
                PicoChildLimit.EFFECTIVE -> {
                    val n = if (override == "64" && stale-- > 0) "32" else effective
                    "  max_phantom_processes=$n\n"
                }
                PicoChildLimit.MONITOR -> monitor
                PicoChildLimit.PROPERTY -> property
                PicoChildLimit.SET -> {
                    beforeWrite()
                    check(journal == override)
                    writes += command
                    override = "64"
                    if (!failSet) effective = "64"
                    if (crashAfterSet) { connected = false; error("disconnect") }
                    ""
                }
                PicoChildLimit.RESET, PicoChildLimit.ORIGINAL_32 -> {
                    check(override == "64" && journal != null)
                    writes += command
                    override = if (command == PicoChildLimit.RESET) "null" else "32"
                    effective = "32"
                    ""
                }
                else -> error("unexpected command")
            }
        }
        fun limit() = PicoChildLimit(::shell, { check(canStore); journal = it }, { delay++ })
    }

    @Test fun exactRoundTripForBothKindsOf32() {
        for (value in listOf("32", "null")) with(Device()) {
            override = value
            assertTrue(limit().read().eligible)
            assertEquals(64, limit().apply { true }.effective)
            assertEquals(value, journal)
            assertEquals(32, limit().restore(checkNotNull(journal)).effective)
            assertNull(journal)
            assertEquals(value, override)
            assertEquals(listOf(PicoChildLimit.SET,
                if (value == "32") PicoChildLimit.ORIGINAL_32 else PicoChildLimit.RESET), writes)
        }
    }

    @Test fun disabledOrUnclearMonitoringNeverWrites() {
        for (v in listOf("false", "0", "no", "denied")) {
            for (global in listOf(true, false)) with(Device()) {
                if (global) monitor = v else property = v
                assertFalse(limit().apply { true }.eligible)
                assertTrue(writes.isEmpty())
                assertNull(journal)
            }
        }
    }

    @Test fun preservesOtherLimitsIncludingExisting64() {
        for (v in listOf("16", "63", "64", "96", "2147483647")) with(Device()) {
            override = v
            assertFalse(limit().apply { true }.eligible)
            assertTrue(writes.isEmpty())
            assertNull(journal)
        }
        with(Device()) {
            effective = "64"
            assertFalse(limit().apply { true }.eligible)
            assertTrue(writes.isEmpty())
        }
    }

    @Test fun journalOrReadErrorBlocksChanges() {
        for (change in listOf<Device.() -> Unit>({ override = "" }, { override = "Permission denied" },
            { effective = "32\nmax_phantom_processes=32" }, { effective = "unknown" }, { canStore = false })) with(Device()) {
            change()
            assertTrue(runCatching { limit().apply { true } }.isFailure)
            assertTrue(writes.isEmpty())
        }
    }

    @Test fun lostConnectionCanBeRecoveredInFreshInstance() = with(Device()) {
        crashAfterSet = true
        assertTrue(runCatching { limit().apply { true } }.isFailure)
        assertEquals("null", journal)
        connected = true
        assertEquals(32, limit().restore(checkNotNull(journal)).effective)
        assertEquals("null", override)
        assertNull(journal)
    }

    @Test fun verifiesEffectiveLimitAndRevertsOnTimeout() = with(Device()) {
        failSet = true
        assertTrue(runCatching { limit().apply { true } }.isFailure)
        assertEquals(10, delay)
        assertEquals(listOf(PicoChildLimit.SET, PicoChildLimit.RESET), writes)
        assertNull(journal)
    }

    @Test fun acceptsDelayedFrameworkApply() = with(Device()) {
        stale = 3
        assertEquals(64, limit().apply { true }.effective)
        assertEquals(3, delay)
    }

    @Test fun stoppingMidLaunchRestoresImmediately() = with(Device()) {
        var running = true
        beforeWrite = { running = false }
        assertEquals(32, limit().apply { running }.effective)
        assertNull(journal)
    }

    @Test fun stoppingBeforeWriteDoesNotTouchSetting() = with(Device()) {
        var guard = 0
        limit().apply { ++guard == 1 }
        assertNull(journal)
        assertTrue(writes.isEmpty())
    }

    @Test fun leavesExternalChangeAloneDuringStartupAndShutdown() = with(Device()) {
        var guard = 0
        limit().apply { if (++guard == 2) override = "48"; true }
        assertTrue(writes.isEmpty())
        assertNull(journal)
        override = "null"
        limit().apply { true }
        override = "96"
        effective = "96"
        assertEquals(96, limit().restore(checkNotNull(journal)).effective)
        assertEquals(listOf(PicoChildLimit.SET), writes)
        assertNull(journal)
        assertTrue(runCatching { limit().restore("other") }.isFailure)
    }
}
