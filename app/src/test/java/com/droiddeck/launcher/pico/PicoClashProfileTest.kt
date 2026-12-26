package com.droiddeck.launcher.pico

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PicoClashProfileTest {
    private val basic = """
        proxies:
          - {name: localtest, type: socks5, server: 192.0.2.1, port: 1080}
        proxy-groups:
          - {name: TEST, type: select, proxies: [localtest]}
        rules:
          - MATCH,TEST
    """.trimIndent()

    @Test fun inlineProfilePreservesNodesAndRules() {
        val modified = PicoClashProfile.read(basic.byteInputStream())
        assertTrue(modified.contains("localtest"))
        assertTrue(modified.contains("MATCH,TEST"))
    }

    @Test fun incomingProfileCannotAddListenersOrTunSettings() {
        val risky = basic + "\nexternal-controller: '0.0.0.0:9090'\nallow-lan: true\nmixed-port: 7890\ntun: {enable: true}"
        val normalized = PicoClashProfile.read(risky.byteInputStream())
        assertFalse(normalized.contains("external-controller"))
        assertFalse(normalized.contains("mixed-port"))
        assertFalse(normalized.contains("tun:"))
        assertTrue(normalized.contains("allow-lan: false"))
    }

    @Test fun invalidExternalSourcesAndDuplicatesAreRejected() {
        assertTrue(runCatching { PicoClashProfile.read((basic + "\nproxy-providers: {remote: {type: http}}").byteInputStream()) }.isFailure)
        assertTrue(runCatching { PicoClashProfile.read((basic + "\nproxies: []").byteInputStream()) }.isFailure)
        assertTrue(runCatching { PicoClashProfile.read(basic.replace("port: 1080", "port: 1080, certificate: /private/file").byteInputStream()) }.isFailure)
    }
}

