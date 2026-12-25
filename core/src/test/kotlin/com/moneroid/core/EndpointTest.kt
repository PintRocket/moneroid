package com.moneroid.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import com.moneroid.core.net.Endpoint
import com.moneroid.core.net.Transport

class EndpointTest {
    private fun ep(h: String) = Endpoint(h, 18089, Transport.CLEARNET, tls = true)

    @Test fun acceptsDnsNameAndOnion() {
        ep("node.example.org")
        Endpoint("abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx.onion", 18089, Transport.TOR, tls = false)
    }

    @Test fun onionRequiresTor() {
        assertThrows(IllegalArgumentException::class.java) {
            Endpoint("abc.onion", 18089, Transport.CLEARNET, tls = false)
        }
    }

    @Test fun rejectsInjectionAndHomoglyphs() {
        listOf("evil.com/x", "a b", "user@host", "nоde.org" /* Cyrillic o */, "", "-a.com", "a..b")
            .forEach { h -> assertThrows(h, IllegalArgumentException::class.java) { ep(h) } }
    }

    @Test fun rejectsBadPort() {
        assertThrows(IllegalArgumentException::class.java) { Endpoint("a.org", 0, Transport.TOR, true) }
        assertThrows(IllegalArgumentException::class.java) { Endpoint("a.org", 65536, Transport.TOR, true) }
    }

    @Test fun describeIsExplicit() {
        assertEquals(
            "https://node.example.org:18089 via tor",
            Endpoint("node.example.org", 18089, Transport.TOR, tls = true).describe(),
        )
    }

    @Test fun ipv6IsCanonicalizedPerRfc5952() {
        mapOf(
            "2001:0DB8:0000:0000:0000:0000:0000:0001" to "2001:db8::1",
            "[2001:db8::1]" to "2001:db8::1",
            "2001:db8:0:0:1:0:0:1" to "2001:db8::1:0:0:1", // leftmost of equal runs
            "2001:db8:0:1:1:1:1:1" to "2001:db8:0:1:1:1:1:1", // a single zero group is not compressed
            "::" to "::",
            "::1" to "::1",
            "fe80::" to "fe80::",
            "::ffff:192.0.2.1" to "::ffff:c000:201",
        ).forEach { (input, canonical) ->
            val e = ep(input)
            assertEquals(input, canonical, e.host)
            assertTrue(e.isIpv6)
        }
    }

    @Test fun ipv6SpellingsAreTheSameEndpoint() {
        assertEquals(ep("2001:db8::1"), ep("[2001:0db8:0:0::0001]"))
        assertEquals(ep("2001:db8::1").hashCode(), ep("2001:DB8::1").hashCode())
    }

    @Test fun ipv6IsBracketedInDescribe() {
        assertEquals("https://[2001:db8::1]:18089 via clearnet", ep("2001:db8::1").describe())
    }

    @Test fun rejectsMalformedIpv6() {
        listOf(
            "fe80::1%wlan0", // zone ID
            "1::2::3", // two "::"
            ":::", "1:::2",
            "1:2:3:4:5:6:7", // too few groups without "::"
            "1:2:3:4:5:6:7:8:9", // too many
            "1:2:3:4::5:6:7:8", // "::" must stand for at least one group
            "12345::", // group too long
            "g::1", // not hex
            "::1.2.3", "::256.1.1.1", "::01.2.3.4", // bad IPv4 tail
            "1.2.3.4::", // IPv4 only allowed at the end
            "[::1", "1:", ":1",
        ).forEach { h -> assertThrows(h, IllegalArgumentException::class.java) { ep(h) } }
    }

    @Test fun ipv4AndNamesAreNotIpv6() {
        assertFalse(ep("192.0.2.1").isIpv6)
        assertFalse(ep("node.example.org").isIpv6)
    }
}
