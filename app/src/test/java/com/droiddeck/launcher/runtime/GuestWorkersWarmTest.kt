package com.droiddeck.launcher.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestWorkersWarmTest {
    @Test
    fun lateConnectionsCannotRefillTheLaunchPoolAfterItShrinks() {
        for (early in 0..16) {
            val warm = ArrayDeque<Int>()
            repeat(early) { assertTrue(GuestWorkers.keepWarm(warm, it, 16)) }
            while (warm.size > 2) warm.removeLast()
            for (slot in early until 16) {
                assertEquals(slot < 2, GuestWorkers.keepWarm(warm, slot, 2))
            }
            assertEquals(listOf(0, 1), warm.toList())
        }
    }

    @Test
    fun aBorrowedWorkerLeavesRoomForOneLateConnection() {
        val warm = ArrayDeque(listOf(1, 2))
        assertEquals(1, warm.removeFirst())
        assertTrue(GuestWorkers.keepWarm(warm, 3, 2))
        assertFalse(GuestWorkers.keepWarm(warm, 4, 2))
        assertEquals(listOf(2, 3), warm.toList())
    }

    @Test
    fun aStoppedSessionKeepsNoPendingConnections() {
        val warm = ArrayDeque<Int>()
        assertFalse(GuestWorkers.keepWarm(warm, 1, 0))
        assertTrue(warm.isEmpty())
    }
}
