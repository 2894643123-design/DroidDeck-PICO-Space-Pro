package com.droiddeck.launcher.gpu
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockLogMemoryTest {
    @Test fun memoryAndSwapUseMiB() {
        assertEquals(" | memAvail 1927 MiB swapUsed 10450 MiB",
            ClockLogComponent.memoryField("MemAvailable: 1973248 kB\nSwapTotal: 20971520 kB\nSwapFree: 10270720 kB"))
    }
    @Test fun missingOrInvalidCountersFailSoft() {
        assertEquals("", ClockLogComponent.memoryField(null))
        assertEquals("", ClockLogComponent.memoryField("MemAvailable: error"))
        assertEquals(" | memAvail 1 MiB", ClockLogComponent.memoryField("MemAvailable: 1024 kB\nSwapTotal: 200 kB\nSwapFree: 300 kB"))
    }
}