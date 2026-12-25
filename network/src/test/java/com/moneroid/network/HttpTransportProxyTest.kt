package com.moneroid.network

import com.moneroid.core.net.Endpoint
import com.moneroid.core.net.NodeTarget
import com.moneroid.core.net.ProxyConfig
import com.moneroid.core.net.Purpose
import com.moneroid.core.net.RpcRequest
import com.moneroid.core.net.RpcResult
import com.moneroid.core.net.Transport as Via
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real sockets, on localhost only: what the network log says when the proxy fails. */
class HttpTransportProxyTest {
    private fun failure(proxyPort: Int): String {
        val node = NodeTarget(Endpoint("node.example.org", 38089, Via.TOR, tls = true), null)
        val grant = Grant(1, node, ProxyConfig("127.0.0.1", proxyPort))
        val request = RpcRequest("POST", "/json_rpc", "application/json", ByteArray(0))
        val r = runBlocking { HttpTransport().execute(request, grant, ConsentRecord(1, 1, node.endpoint, Purpose.NODE_RPC)) { true } }
        return (r as RpcResult.Failed).reason
    }

    @Test fun proxyNotRunning() {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort } // free again
        assertEquals("proxy not reachable, is Orbot running?", failure(port))
    }

    /** SOCKS5 reply 2, "not allowed by ruleset": Tor's answer when no exit relay allows the port. */
    @Test fun proxyRefusesTheNodeAndGetsItsNameUnresolved() {
        var asked = ""
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val proxy = thread {
                server.accept().use { s ->
                    val input = DataInputStream(s.getInputStream())
                    input.readByte()
                    input.skipBytes(input.readUnsignedByte())
                    s.getOutputStream().write(byteArrayOf(5, 0)) // no authentication
                    val head = ByteArray(4).also(input::readFully)
                    assertEquals(3, head[3].toInt()) // DOMAINNAME
                    asked = String(ByteArray(input.readUnsignedByte()).also(input::readFully), Charsets.US_ASCII)
                    input.readUnsignedShort()
                    s.getOutputStream().write(byteArrayOf(5, 2, 0, 1, 0, 0, 0, 0, 0, 0))
                }
            }
            val reason = failure(server.localPort)
            proxy.join()
            assertTrue(reason, reason.startsWith("proxy refused the node (SOCKS"))
            assertEquals("node.example.org", asked)
        }
    }

    @Test fun addressesStayOutOfTheLog() {
        val e = SocketException("failed to connect to /10.0.0.5 (port 1) from /192.168.1.7 (port 2): connect failed: ENETUNREACH (Network is unreachable)")
        assertEquals("SocketException ENETUNREACH", failureReason(e, viaProxy = false))
        assertEquals("SocketException", failureReason(SocketException("secret 10.0.0.5"), viaProxy = false))
    }
}
