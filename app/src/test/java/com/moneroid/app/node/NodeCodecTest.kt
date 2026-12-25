package com.moneroid.app.node

import com.moneroid.core.net.ProxyConfig
import com.moneroid.core.net.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeCodecTest {
    private val onion = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx.onion"
    private val nodes = listOf(
        NodeConfig("a1", onion, 38081, Transport.TOR, tls = false),
        NodeConfig("b2", "2001:DB8::1", 38089, Transport.CLEARNET, tls = true, user = "me", password = "pässwörd", trusted = true),
    )
    private val settings = NodeSettings(ProxyConfig("127.0.0.1", 9150), nodes)

    @Test fun roundTripsEverythingAndStoresNoActiveNode() {
        val back = NodeCodec.decode(NodeCodec.encode(settings))!!
        assertEquals(settings.proxy, back.proxy)
        assertEquals(nodes, back.nodes) // equals compares every connection field
        assertEquals("[2001:db8::1]:38089", back.nodes[1].label())
        assertTrue(back.nodes[1].trusted)
        assertNull(NodeCodec.decode(NodeCodec.encode(settings.copy(proxy = null)))!!.proxy) // empty field
    }

    @Test fun readsDevBuild5Lists() {
        // Version 1: proxy always present, no trusted flag. Hand-built.
        val b = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(b).use { o ->
            o.writeInt(0x4D4E4F44); o.writeByte(1)
            o.writeUTF("127.0.0.1"); o.writeInt(9050)
            o.writeInt(1)
            o.writeUTF("a1"); o.writeUTF(onion); o.writeInt(38081); o.writeByte(Transport.TOR.ordinal)
            o.writeBoolean(false); o.writeUTF(""); o.writeUTF(""); o.writeBoolean(false)
        }
        val back = NodeCodec.decode(b.toByteArray())!!
        assertEquals(ProxyConfig.ORBOT, back.proxy)
        assertEquals(listOf(nodes[0]), back.nodes)
        assertFalse(back.nodes[0].trusted)
    }

    @Test fun dropsPinsSavedByDevBuild6() {
        // Version 2: optional proxy, a pin per node, trusted flag.
        val b = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(b).use { o ->
            o.writeInt(0x4D4E4F44); o.writeByte(2)
            o.writeBoolean(false)
            o.writeInt(1)
            o.writeUTF("b2"); o.writeUTF("2001:DB8::1"); o.writeInt(38089); o.writeByte(Transport.CLEARNET.ordinal)
            o.writeBoolean(true); o.writeUTF("me"); o.writeUTF("pässwörd")
            o.writeBoolean(true); o.write(ByteArray(32) { 7 })
            o.writeBoolean(true)
        }
        val back = NodeCodec.decode(b.toByteArray())!!
        assertNull(back.proxy)
        assertEquals(listOf(nodes[1]), back.nodes)
    }

    @Test fun damagedOrForeignDataFailsClosed() {
        val good = NodeCodec.encode(settings)
        assertNull(NodeCodec.decode(good.copyOf(good.size - 1)))
        assertNull(NodeCodec.decode(good + 0))
        assertNull(NodeCodec.decode(ByteArray(0)))
        val badMagic = good.copyOf().also { it[0] = 0 }
        assertNull(NodeCodec.decode(badMagic))
        // A stored .onion node that claims clearnet is rejected by Endpoint, not loaded.
        val leaky = NodeSettings(ProxyConfig.ORBOT, listOf(nodes[0].copy(transport = Transport.CLEARNET)))
        assertNull(NodeCodec.decode(NodeCodec.encode(leaky)))
    }

    @Test fun editsThatEndConsentAreDetected() {
        val n = nodes[1]
        assertTrue(n.sameConnection(n.copy()))
        assertFalse(n.sameConnection(n.copy(port = 1)))
        assertFalse(n.sameConnection(n.copy(password = "x")))
        assertFalse(n.sameConnection(n.copy(tls = false)))
        assertTrue(n.sameConnection(n.copy(trusted = false))) // applies next step, no disconnect
    }

    /** A proxy, once entered, carries every node; without one only direct nodes connect. */
    @Test fun proxyCarriesEveryNode() {
        val direct = nodes.first { it.transport == Transport.CLEARNET }
        val proxyOnly = direct.copy(transport = Transport.TOR)
        assertEquals(Transport.TOR, direct.target(ProxyConfig.ORBOT)!!.endpoint.transport)
        assertEquals(Transport.TOR, proxyOnly.target(ProxyConfig.ORBOT)!!.endpoint.transport)
        assertEquals(Transport.CLEARNET, direct.target(null)!!.endpoint.transport)
        assertNull(proxyOnly.target(null)) // never falls back to a direct connection
    }
}
