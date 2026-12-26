package com.droiddeck.launcher.pico

import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class PicoClashSubscriptionTest {
    private val yaml = """
        proxies:
          - {name: NodeA, type: socks5, server: 192.0.2.1, port: 1080}
          - {name: NodeB, type: socks5, server: 192.0.2.2, port: 1080}
        proxy-groups:
          - {name: Proxy, type: select, proxies: [NodeA, NodeB, DIRECT]}
        rules:
          - MATCH,Proxy
    """.trimIndent()

    private class Reply(url: URL, val code: Int = 200, val body: String = "",
                        val location: String? = null, val length: Long = body.toByteArray().size.toLong()) : HttpURLConnection(url) {
        var closed = false
        override fun getResponseCode() = code
        override fun getContentLengthLong() = length
        override fun getHeaderField(name: String) = if (name == "Location") location else null
        override fun getInputStream() = body.byteInputStream()
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun connect() {}
    }

    @Test fun importsHttpsAndListsNodes() {
        val opened = mutableListOf<Reply>()
        val actual = PicoClashSubscription.download("https://example.test/config?token=fake") {
            Reply(it, body = yaml).also(opened::add)
        }
        assertEquals(listOf(PicoClashProfile.Group("Proxy", listOf("NodeA","NodeB","DIRECT"))),
            PicoClashProfile.groups(actual))
        assertTrue(opened.single().closed)
        assertFalse(opened.single().instanceFollowRedirects)
    }

    @Test fun followsHttpsRedirectButRejectsDowngrade() {
        val count = mutableListOf<Reply>()
        PicoClashSubscription.download("https://example.test/config") {
            (if (count.isEmpty()) Reply(it, 302, location = "/other") else Reply(it, body = yaml)).also(count::add)
        }
        assertEquals(2,count.size)
        assertEquals("/other",count.last().url.path)
        val attempts = mutableListOf<Reply>()
        assertTrue(runCatching {
            PicoClashSubscription.download("https://example.test/config") {
                Reply(it,302,location = "http://example.test/unsafe").also(attempts::add)
            }
        }.isFailure)
        assertEquals(1,attempts.size)
        assertTrue(attempts.single().closed)
    }

    @Test fun invalidUrlsAndTooLargeOrHtmlFail() {
        listOf("http://example.test", "file:///private", "https://user:password@example.test", "https://example.test/#secret").forEach {
            assertTrue(runCatching { PicoClashSubscription.validate(it) }.isFailure)
        }
        for (body in listOf("<html>login</html>", "a".repeat(PicoClashProfile.LIMIT + 1))) {
            assertTrue(runCatching { PicoClashSubscription.download("https://example.test/config") { Reply(it,body = body) } }.isFailure)
        }
        assertTrue(runCatching { PicoClashSubscription.download("https://example.test/config") { Reply(it,403) } }.isFailure)
    }

    @Test fun explicitGlobalModeKeepsInlineNodesAndDiscardsExternalRules() {
        val external = yaml + "\nrule-providers: {remote: {type: http, url: 'https://example.test/rules'}}"
        assertTrue(runCatching { PicoClashProfile.read(external.byteInputStream()) }.isFailure)
        val actual = PicoClashProfile.read(external.byteInputStream(), true)
        assertFalse(actual.contains("rule-providers"))
        assertFalse(actual.contains("MATCH,Proxy"))
        assertEquals(listOf(PicoClashProfile.Group("GLOBAL",listOf("NodeA","NodeB","DIRECT"))),PicoClashProfile.groups(actual))
    }

    @Test fun invalidGroupReferencesAndCyclesFail() {
        assertTrue(runCatching { PicoClashProfile.read(yaml.replace("[NodeA, NodeB, DIRECT]", "[Missing]").byteInputStream()) }.isFailure)
        assertTrue(runCatching { PicoClashProfile.read(yaml.replace("[NodeA, NodeB, DIRECT]", "[Proxy]").byteInputStream()) }.isFailure)
    }
}