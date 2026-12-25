package com.moneroid.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeLinkTest {
    private val onion = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx.onion"
    private fun p(s: String) = NodeLink.parse(s, 18081)

    @Test fun pastedLinks() {
        assertEquals(NodeLink("node.example.org", 5555, true), p("https://node.example.org:5555"))
        assertEquals(NodeLink("node.example.org", 5555, false), p("http://node.example.org:5555"))
        assertEquals(NodeLink("node.example.org", 5555, true), p("  HTTPS://node.example.org:5555/ "))
        assertEquals(NodeLink(onion, 18089, false), p("http://$onion:18089"))
        assertEquals(NodeLink(onion, 18089, true), p("https://$onion:18089"))
    }

    @Test fun withoutSchemeOrPort() {
        assertEquals(NodeLink("node.example.org", 18089, true), p("node.example.org:18089"))
        assertEquals(NodeLink("node.example.org", 18081, true), p("node.example.org"))
        assertEquals(NodeLink(onion, 18081, false), p(onion))
        assertEquals(NodeLink("node.example.org", 443, true), p("https://node.example.org"))
        assertEquals(NodeLink(onion, 80, false), p("http://$onion/"))
    }

    @Test fun ipv6() {
        assertEquals(NodeLink("[2001:db8::1]", 18089, true), p("https://[2001:db8::1]:18089"))
        assertEquals(NodeLink("2001:db8::1", 18081, true), p("2001:db8::1"))
    }

    @Test fun notAnAddress() {
        for (bad in listOf("", "https://", "ftp://node.example.org:21", "node.example.org:", "node.example.org:0", "node.example.org:65536", "node.example.org:18a", "[2001:db8::1", "https://node.example.org:18081/json_rpc")) {
            assertNull(bad, p(bad))
        }
    }

    @Test fun theUrlOfAnEndpointParsesBack() {
        val e = Endpoint("2001:db8::1", 18089, Transport.CLEARNET, tls = true)
        assertEquals("https://[2001:db8::1]:18089", e.url)
        assertEquals(NodeLink("[2001:db8::1]", 18089, true), p(e.url))
    }
}
