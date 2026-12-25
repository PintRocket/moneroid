package com.moneroid.core

import com.moneroid.core.net.Endpoint
import com.moneroid.core.net.NodeTarget
import com.moneroid.core.net.ProxyConfig
import com.moneroid.core.net.Transport
import com.moneroid.core.wallet.SyncProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeModelTest {
    @Test fun proxyMustBeAnIpLiteral() {
        assertEquals("127.0.0.1:9050", ProxyConfig.ORBOT.toString())
        assertEquals("[::1]:9050", ProxyConfig("[0:0::1]", 9050).toString())
        for (bad in listOf("localhost", "orbot.example", "256.0.0.1", "01.2.3.4", "")) {
            assertTrue(bad, runCatching { ProxyConfig(bad, 9050) }.isFailure)
        }
        assertTrue(runCatching { ProxyConfig("127.0.0.1", 0) }.isFailure)
    }

    @Test fun plainHttpOnlyForOnion() {
        val onion = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx.onion"
        NodeTarget(Endpoint(onion, 38081, Transport.TOR, tls = false), null)
        NodeTarget(Endpoint("node.example.org", 38089, Transport.CLEARNET, tls = true), null)
        for (via in Transport.entries) {
            assertTrue(runCatching { NodeTarget(Endpoint("node.example.org", 38081, via, tls = false), null) }.isFailure)
        }
    }

    @Test fun progressNeverShowsDoneWhileBlocksRemain() {
        assertEquals(0, SyncProgress.percent(base = 1000, wallet = 1000, daemon = 2000))
        assertEquals(3, SyncProgress.idleSteps(previous = 2, before = 1000, after = 1000, fetched = 0))
        assertEquals(0, SyncProgress.idleSteps(previous = 2, before = 1000, after = 1001, fetched = 0))
        assertEquals(0, SyncProgress.idleSteps(previous = 2, before = 1000, after = 1000, fetched = 1))
        assertEquals(50, SyncProgress.percent(base = 1000, wallet = 1500, daemon = 2000))
        assertEquals(99, SyncProgress.percent(base = 0, wallet = 1_999_999, daemon = 2_000_000))
        assertEquals(100, SyncProgress.percent(base = 0, wallet = 2000, daemon = 2000))
        assertFalse(SyncProgress.caughtUp(wallet = 10, daemon = 0)) // no daemon height: not synced
        assertTrue(SyncProgress.caughtUp(wallet = 10, daemon = 10))
    }
}
