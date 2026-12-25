package com.moneroid.network

import com.moneroid.core.net.Endpoint
import com.moneroid.core.net.NetworkState
import com.moneroid.core.net.NodeTarget
import com.moneroid.core.net.ProxyConfig
import com.moneroid.core.net.Purpose
import com.moneroid.core.net.RpcRequest
import com.moneroid.core.net.RpcResult
import com.moneroid.core.net.Transport as Via
import java.io.ByteArrayInputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeGatewayTest {
    private val a = NodeTarget(Endpoint("node-a.example.org", 38089, Via.CLEARNET, tls = true), null)
    private val b = NodeTarget(Endpoint("abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx.onion", 38081, Via.TOR, tls = false), null)
    private val req = RpcRequest("POST", "/json_rpc", "application/json", ByteArray(0))

    /**
     * Stands in for the network. Fails the test if it is ever reached without a consent
     * record the gateway recorded, for the current grant's node.
     */
    private class AuditingTransport : Transport {
        lateinit var gateway: NodeGateway
        val seen = mutableListOf<Pair<ConsentRecord, Grant>>()
        var closed = 0
        /** Runs between the gateway's checks and the "socket", like a slow connect. */
        var beforeConnect: () -> Unit = {}

        override suspend fun execute(request: RpcRequest, grant: Grant, consent: ConsentRecord, stillAllowed: () -> Boolean): RpcResult {
            assertTrue("network reached without a recorded consent", gateway.consentRecords().any { it === consent })
            assertEquals(grant.endpoint, consent.endpoint)
            assertEquals(grant.id, consent.grantId)
            beforeConnect()
            if (!stillAllowed()) return RpcResult.Offline
            seen += consent to grant
            return RpcResult.Ok(200, 0, ByteArrayInputStream(ByteArray(0)))
        }

        override fun closeAll() { closed++ }
        override val largestResponseBytes: Long = 0
    }

    private fun gateway(): Pair<NodeGateway, AuditingTransport> {
        val t = AuditingTransport()
        return NodeGateway(t).also { t.gateway = it } to t
    }

    @Test fun startsOfflineAndNothingLeavesBeforeATap() = runTest {
        val (g, t) = gateway()
        assertEquals(NetworkState.Offline, g.state.value)
        assertSame(RpcResult.Offline, g.rpc(req, Purpose.NODE_RPC))
        assertEquals(0, t.seen.size)
        assertEquals(0, g.consentRecords().size)
    }

    @Test fun requestsGoOnlyToTheTappedNodeEachWithItsOwnRecord() = runTest {
        val (g, t) = gateway()
        g.connect(a, null)
        assertEquals(NetworkState.Online(a.endpoint), g.state.value)
        repeat(3) { assertTrue(g.rpc(req, Purpose.NODE_RPC) is RpcResult.Ok) }
        g.connect(b, ProxyConfig.ORBOT)
        assertTrue(g.rpc(req, Purpose.NODE_RPC) is RpcResult.Ok)

        assertEquals(4, t.seen.size)
        assertEquals(4, t.seen.map { it.first.id }.toSet().size)
        assertTrue(t.seen.take(3).all { it.second.endpoint == a.endpoint })
        assertEquals(b.endpoint, t.seen.last().second.endpoint)
        assertEquals(Via.TOR, t.seen.last().second.endpoint.transport)
    }

    @Test fun goOfflineEndsTheGrantAndNothingReconnects() = runTest {
        val (g, t) = gateway()
        g.connect(a, null)
        g.rpc(req, Purpose.NODE_RPC)
        g.goOffline()
        assertEquals(NetworkState.Offline, g.state.value)
        assertTrue(t.closed >= 1)
        repeat(3) { assertSame(RpcResult.Offline, g.rpc(req, Purpose.NODE_RPC)) }
        assertEquals(1, t.seen.size)
    }

    @Test fun killSwitchDuringARequestStopsItBeforeTheSocket() = runTest {
        val (g, t) = gateway()
        g.connect(a, null)
        t.beforeConnect = { g.goOffline() }
        assertSame(RpcResult.Offline, g.rpc(req, Purpose.NODE_RPC))
        assertEquals(0, t.seen.size)
    }

    @Test fun tappingAnotherNodeEndsRequestsStartedUnderTheOldOne() = runTest {
        val (g, t) = gateway()
        g.connect(a, null)
        t.beforeConnect = { t.beforeConnect = {}; g.connect(b, ProxyConfig.ORBOT) }
        assertSame(RpcResult.Offline, g.rpc(req, Purpose.NODE_RPC))
        assertTrue(g.rpc(req, Purpose.NODE_RPC) is RpcResult.Ok)
        assertEquals(listOf(b.endpoint), t.seen.map { it.second.endpoint })
    }

    @Test fun torNodeWithoutProxyIsRefused() {
        val (g, _) = gateway()
        assertTrue(runCatching { g.connect(b, null) }.isFailure)
        assertEquals(NetworkState.Offline, g.state.value)
    }

    @Test fun digestMatchesRfc2617Example() {
        // RFC 2617 section 3.5.
        val c = DigestChallenge.parse(
            "Digest realm=\"testrealm@host.com\", qop=\"auth,auth-int\", " +
                "nonce=\"dcd98b7102dd2f0e8b11d0f600bfb0c093\", opaque=\"5ccc069c403ebaf9f0171e9517f40e41\"",
        )!!
        assertEquals(
            "6629fae49393a05397450978507c4ef1",
            Digest.response(c, "Mufasa", "Circle Of Life", "GET", "/dir/index.html", "00000001", "0a4f113b"),
        )
        val header = Digest.authorization(c, "Mufasa", "Circle Of Life", "GET", "/dir/index.html")
        assertTrue(header.contains("nc=00000001") && header.contains("opaque=\"5ccc069c403ebaf9f0171e9517f40e41\""))
        assertTrue(Digest.authorization(c, "Mufasa", "x", "GET", "/").contains("nc=00000002"))
        assertEquals(null, DigestChallenge.parse("Basic realm=\"x\""))
        assertEquals(null, DigestChallenge.parse("Digest realm=\"x\", nonce=\"y\", algorithm=SHA-256"))
    }
}
