package com.droiddeck.launcher.session

import com.droiddeck.launcher.session.GuestLeftovers.SessionMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicoGuestLeaseTest {
    @Test fun currentOwnerAndUnreadableLivePidAreNeverTreatedAsDead() {
        assertFalse(PicoGuestLease.staleOwner(120L, 120L, true))
        assertFalse(PicoGuestLease.staleOwner(120L, null, true))
        assertFalse(PicoGuestLease.staleOwner(0L, null, false))
    }

    @Test fun absentOwnerAndReusedPidAreStale() {
        assertTrue(PicoGuestLease.staleOwner(120L, null, false))
        assertTrue(PicoGuestLease.staleOwner(120L, 500L, true))
    }

    @Test fun scopeRequiresExactMarkerOwnUidAndStartTimeForDescendants() {
        val uid = 10159
        val rows = listOf(
            SessionMember(8, 1, 21, uid, true),       // daemon reparented to init
            SessionMember(9, 8, 22, uid, false),      // same cohort, env sanitized
            SessionMember(10, 8, 23, 10211, false),   // foreign UID
            SessionMember(11, 1, 24, uid, false),     // unrelated same-UID helper
            SessionMember(12, 1, 25, uid, true),      // explicitly spared process
            SessionMember(13, 12, 26, uid, false),    // independent spared subtree
            SessionMember(14, 1, 27, 10211, true),    // foreign UID spoofed exact marker
        )
        assertEquals(mapOf(8 to 21L, 9 to 22L), GuestLeftovers.markedSessionMembers(rows, uid, setOf(12)))
        assertEquals(emptyMap<Int, Long>(), GuestLeftovers.markedSessionMembers(rows.map { it.copy(marked = false) }, uid, emptySet()))
    }

    @Test fun aDifferentGenerationCookieCannotAuthorizeCleanup() {
        val wanted = "DD_PICO_GUEST_LEASE=11112222333344445555666677778888"
        assertTrue(GuestLeftovers.carries("HOME=/root\u0000$wanted\u0000".toByteArray(), wanted))
        assertFalse(GuestLeftovers.carries("${wanted}9\u0000".toByteArray(), wanted))
        assertFalse(GuestLeftovers.carries("DD_PICO_GUEST_LEASE=11112222333344445555666677778889\u0000".toByteArray(), wanted))
    }
}
