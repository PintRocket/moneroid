package com.moneroid.network

import com.moneroid.core.net.NetworkLimits
import com.moneroid.core.net.RpcRequest
import com.moneroid.core.net.RpcResult
import com.moneroid.core.net.Transport as Via
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The platform HttpURLConnection. One connection per request ("Connection:
 * close"), so Go offline leaves no idle pooled socket behind.
 *
 * Tor: SOCKS5 to the proxy, which is an IP literal. Android's client passes the node's
 * host name to the proxy unresolved (RouteSelector uses createUnresolved for SOCKS, and
 * SocksSocketImpl sends it as DOMAINNAME), so no DNS query leaves the phone; a proxy
 * that only speaks SOCKS4 fails instead of resolving locally.
 */
internal class HttpTransport(
    private val maxResponseBytes: Long = NetworkLimits.DEFAULT_MAX_RESPONSE_BYTES,
) : Transport {
    private class Call(val conn: HttpURLConnection) {
        @Volatile var cancelled = false
    }

    private val live: MutableSet<Call> = ConcurrentHashMap.newKeySet()
    private val largest = AtomicLong(0)

    override val largestResponseBytes: Long get() = largest.get()

    override suspend fun execute(
        request: RpcRequest,
        grant: Grant,
        consent: ConsentRecord,
        stillAllowed: () -> Boolean,
    ): RpcResult = withContext(Dispatchers.IO) {
        check(consent.grantId == grant.id && consent.endpoint == grant.endpoint)
        var r = exchange(request, grant, stillAllowed, grant.digest.get())
        // A login node answers 401 with a fresh challenge (first request, or stale nonce).
        if (r is Reply.Challenge && grant.node.login != null) {
            grant.digest.set(r.challenge)
            r = exchange(request, grant, stillAllowed, r.challenge)
        }
        when (r) {
            is Reply.Done -> r.result
            is Reply.Challenge -> RpcResult.Ok(401, 0, ByteArrayInputStream(ByteArray(0)))
        }
    }

    private sealed interface Reply {
        class Done(val result: RpcResult) : Reply
        class Challenge(val challenge: DigestChallenge) : Reply
    }

    private fun exchange(request: RpcRequest, grant: Grant, stillAllowed: () -> Boolean, challenge: DigestChallenge?): Reply {
        val ep = grant.endpoint
        val url = URL("${if (ep.tls) "https" else "http"}://${ep.urlHost}:${ep.port}${request.path}")
        val proxy = when (ep.transport) {
            Via.TOR -> {
                val p = grant.proxy ?: return Reply.Done(RpcResult.Failed("no proxy"))
                // An IP literal: getByName parses it without any lookup.
                Proxy(Proxy.Type.SOCKS, InetSocketAddress(InetAddress.getByName(p.host), p.port))
            }
            Via.CLEARNET -> Proxy.NO_PROXY
        }
        val conn = try {
            url.openConnection(proxy) as HttpURLConnection
        } catch (e: IOException) {
            return Reply.Done(RpcResult.Failed("open: ${e.javaClass.simpleName}"))
        }
        val call = Call(conn)
        live += call
        var keep = false
        try {
            if (conn is HttpsURLConnection) {
                conn.sslSocketFactory = grant.tls.socketFactory
                conn.hostnameVerifier = grant.tls.hostnameVerifier
            }
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.requestMethod = request.method
            conn.setRequestProperty("Connection", "close")
            conn.setRequestProperty("Accept-Encoding", "identity")
            // The platform default names the phone model and Android build; send none.
            conn.setRequestProperty("User-Agent", "")
            if (request.contentType.isNotEmpty()) conn.setRequestProperty("Content-Type", request.contentType)
            val login = grant.node.login
            if (challenge != null && login != null) {
                conn.setRequestProperty("Authorization", Digest.authorization(challenge, login.user, login.password, request.method, request.path))
            }
            if (request.method == "POST") {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(request.body.size)
            }

            if (!stillAllowed() || call.cancelled) return Reply.Done(RpcResult.Offline)
            conn.connect()
            // Go offline may have come while connecting: send nothing then.
            if (!stillAllowed() || call.cancelled) return Reply.Done(RpcResult.Offline)
            if (request.method == "POST") conn.outputStream.use { it.write(request.body) }
            val status = conn.responseCode
            if (!stillAllowed() || call.cancelled) return Reply.Done(RpcResult.Offline)

            if (status == 401 && login != null) {
                DigestChallenge.parse(conn.getHeaderField("WWW-Authenticate"))?.let { return Reply.Challenge(it) }
            }
            if (status !in 200..299) return Reply.Done(RpcResult.Ok(status, 0, ByteArrayInputStream(ByteArray(0))))

            val length = conn.getHeaderField("Content-Length")?.toLongOrNull() ?: -1
            // Unknown length (chunked) can't be checked for truncation across the pipe.
            if (length < 0) return Reply.Done(RpcResult.Failed("no Content-Length"))
            if (length > maxResponseBytes) return Reply.Done(RpcResult.Failed("response over the cap"))
            largest.accumulateAndGet(length) { a, b -> maxOf(a, b) }
            keep = true
            return Reply.Done(RpcResult.Ok(status, length, Body(call, conn.inputStream, length)))
        } catch (e: SecurityException) {
            // Network permission switched off (GrapheneOS toggle): offline, not a crash.
            return Reply.Done(RpcResult.Offline)
        } catch (e: IOException) {
            return Reply.Done(if (call.cancelled) RpcResult.Offline else RpcResult.Failed(failureReason(e, viaProxy = grant.endpoint.transport == Via.TOR)))
        } finally {
            if (!keep) {
                live -= call
                conn.disconnect()
            }
        }
    }

    /** Exactly [length] bytes, then EOF; closing it ends the connection. */
    private inner class Body(private val call: Call, private val input: InputStream, length: Long) : InputStream() {
        private var remaining = length

        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (call.cancelled) throw IOException("offline")
            if (remaining <= 0) return -1
            val n = input.read(b, off, minOf(len.toLong(), remaining).toInt())
            if (n < 0) throw IOException("truncated")
            remaining -= n
            return n
        }

        override fun close() {
            live -= call
            call.conn.disconnect()
        }
    }

    override fun closeAll() {
        for (c in live.toList()) {
            c.cancelled = true
            runCatching { c.conn.disconnect() }
            live -= c
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 60_000 // Tor circuits can be slow to build
        const val READ_TIMEOUT_MS = 120_000
    }
}
