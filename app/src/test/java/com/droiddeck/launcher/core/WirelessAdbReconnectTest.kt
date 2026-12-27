package com.droiddeck.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WirelessAdbReconnectTest {
    private val local = WirelessAdbFix.LOOPBACK
    private val old = 35555
    private val current = 36666

    @Test fun pairedPortsOnlyUseProvidedOrAdvertisedTlsPorts() {
        assertEquals(listOf(current), WirelessAdbFix.pairedPorts(current, old, old) { error("discovery") }.toList())
        assertEquals(listOf(current, old, 44321), WirelessAdbFix.pairedPorts(null, current, old) {
            if (44321 in it) null else {
                assertEquals(setOf(current, old), it)
                44321
            }
        }.toList())
        assertEquals(current, WirelessAdbFix.pairedPorts(null, null, current) { error("discovery") }.first())
        assertEquals(listOf(old), WirelessAdbFix.pairedPorts(null, old, old) { old }.toList())
        assertEquals(emptyList<Int>(), WirelessAdbFix.pairedPorts(null, 5555, 0) { 65536 }.toList())
        check(runCatching { WirelessAdbFix.pairedPorts(5555, current, old) { null }.first() }.isFailure)
    }

    @Test fun localServiceNamesAcceptAndroidDnsFormattingOnly() {
        val type = "_adb-tls-connect._tcp"
        for (name in listOf(type, ".$type.", "$type.local.", "_ADB-TLS-CONNECT._TCP.")) {
            check(WirelessAdbFix.serviceMatches(name, type))
        }
        for (name in listOf(null, "_adb-tls-pairing._tcp", "$type.external", "unrelated.$type")) {
            check(!WirelessAdbFix.serviceMatches(name, type))
        }
    }

    @Test fun staleAnnouncementsDoNotHideAnotherLocalTlsEndpoint() {
        val advertised = listOf(old, current, 39000, 41000)
        assertEquals(advertised, WirelessAdbFix.pairedPorts(null, null, old) { tried ->
            advertised.firstOrNull { it !in tried }
        }.toList())
        var calls = 0
        assertEquals(3, WirelessAdbFix.pairedPorts(null, null, null) { 42000 + calls++ }.count())
        assertEquals(3, calls)
    }

    @Test
    fun localPortRotationWithoutMdnsUsesPairedKeyFallback() {
        var scanned = false
        val result = WirelessAdbFix.chooseConnectPort(
            local, old, property = { old }, advertised = { accept ->
                check(!accept(old))
                null
            }, answers = { it == old }, authenticatedLocal = {
                scanned = true
                current
            },
        )
        assertEquals(current, result)
        check(scanned)
    }

    @Test
    fun localPortFromPropertyAvoidsDiscoveryAndScan() {
        val result = WirelessAdbFix.chooseConnectPort(
            local, old, property = { current }, advertised = { error("unexpected NSD") },
            answers = { it == current }, authenticatedLocal = { error("unexpected scan") },
        )
        assertEquals(current, result)
    }

    @Test
    fun staleLocalAdvertisementDoesNotBlockNextValidPort() {
        val result = WirelessAdbFix.chooseConnectPort(
            local, old, property = { null },
            advertised = { accept -> listOf(old, 35000, current).firstOrNull(accept) },
            answers = { it == current }, authenticatedLocal = { error("unexpected scan") },
        )
        assertEquals(current, result)
    }

    @Test
    fun remoteSavedConnectNeverUsesLocalPropertyOrScan() {
        val result = WirelessAdbFix.chooseConnectPort(
            "203.0.113.10", old, property = { error("unexpected local property") },
            advertised = { accept -> listOf(old).firstOrNull(accept) },
            answers = { error("unexpected local reachability check") },
            authenticatedLocal = { error("unexpected loopback scan") },
        )
        assertNull(result)
    }
}
