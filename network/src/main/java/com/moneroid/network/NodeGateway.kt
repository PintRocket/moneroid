package com.moneroid.network

import com.moneroid.core.net.Endpoint
import com.moneroid.core.net.NetworkGateway
import com.moneroid.core.net.NetworkLogEntry
import com.moneroid.core.net.NetworkState
import com.moneroid.core.net.NodeTarget
import com.moneroid.core.net.ProxyConfig
import com.moneroid.core.net.Purpose
import com.moneroid.core.net.RpcRequest
import com.moneroid.core.net.RpcResult
import com.moneroid.core.net.Transport as Via
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The user's tap on one node (docs/CONSENT.md). Lives until Go offline or the next tap. */
internal class Grant(
    val id: Long,
    val node: NodeTarget,
    val proxy: ProxyConfig?,
) {
    val endpoint: Endpoint get() = node.endpoint

    /** Last digest challenge from the node, reused so most requests need one round trip. */
    val digest = AtomicReference<DigestChallenge?>(null)

    val tls: NodeTls get() = NodeTls
}

/**
 * Proof that one request was covered by a grant. Only [NodeGateway] creates these, and it
 * records each one before handing it to the [Transport]; transports take one as a required
 * argument. Becomes a network log row.
 */
internal class ConsentRecord(
    val id: Long,
    val grantId: Long,
    val endpoint: Endpoint,
    val purpose: Purpose,
)

/** Moves bytes. Knows nothing about consent; the gateway never calls it without a [ConsentRecord]. */
internal interface Transport {
    /**
     * Sends [request] to [grant]'s node, and nowhere else. Must call [stillAllowed]
     * immediately before opening a connection and return Offline if it is false; that
     * closes the window between a request starting and the kill switch.
     */
    suspend fun execute(request: RpcRequest, grant: Grant, consent: ConsentRecord, stillAllowed: () -> Boolean): RpcResult

    /** Aborts every in-flight call and fails every open response stream, before returning. */
    fun closeAll()

    val largestResponseBytes: Long
}

/**
 * Tap-to-connect consent (docs/CONSENT.md). Invariants, each covered by NodeGatewayTest:
 *  1. Starts Offline; nothing reaches [Transport] before a tap.
 *  2. Every transport call carries a [ConsentRecord] the gateway recorded, for the
 *     tapped node's endpoint, under the grant that is current.
 *  3. Go offline, or tapping another node, ends the grant: requests that started under it
 *     are refused or aborted, and nothing reconnects by itself.
 */
internal class NodeGateway(private val transport: Transport) : NetworkGateway {
    private val _state = MutableStateFlow<NetworkState>(NetworkState.Offline)
    override val state: StateFlow<NetworkState> = _state.asStateFlow()

    private val lock = Any()

    // Guarded by `lock`.
    private var epoch = 0L
    private var grant: Grant? = null
    private val records = ArrayDeque<ConsentRecord>()
    private val log = ArrayDeque<NetworkLogEntry>()

    private val nextId = AtomicLong(1)

    override val largestResponseBytes: Long get() = transport.largestResponseBytes

    /** Snapshot of recorded consents, newest last. */
    fun consentRecords(): List<ConsentRecord> = synchronized(lock) { records.toList() }

    override fun networkLog(): List<NetworkLogEntry> = synchronized(lock) { log.toList() }

    override fun clearNetworkLog() {
        synchronized(lock) { log.clear() }
    }

    override fun connect(node: NodeTarget, proxy: ProxyConfig?) {
        require(node.endpoint.transport != Via.TOR || proxy != null) { "Tor needs the proxy" }
        goOffline()
        synchronized(lock) {
            epoch++
            grant = Grant(nextId.getAndIncrement(), node, proxy)
            _state.value = NetworkState.Online(node.endpoint)
        }
    }

    override suspend fun rpc(request: RpcRequest, purpose: Purpose): RpcResult {
        val startEpoch: Long
        val g: Grant
        val record: ConsentRecord
        val entry: NetworkLogEntry
        synchronized(lock) {
            g = grant ?: return RpcResult.Offline
            startEpoch = epoch
            record = ConsentRecord(nextId.getAndIncrement(), g.id, g.endpoint, purpose)
            records.addLast(record)
            if (records.size > MAX_RECORDS) records.removeFirst()
            // Every consent record is a log row (docs/CONSENT.md "Network log").
            entry = NetworkLogEntry(System.currentTimeMillis(), g.endpoint, request.path, request.body.size)
            log.addLast(entry)
            if (log.size > MAX_RECORDS) log.removeFirst()
        }
        val result = try {
            transport.execute(request, g, record) { synchronized(lock) { epoch == startEpoch } }
        } catch (e: Throwable) {
            entry.result = "failed: ${e.javaClass.simpleName}"
            throw e
        }
        return when (result) {
            is RpcResult.Ok -> {
                entry.result = if (result.status in 200..299) "ok" else "http ${result.status}"
                if (result.contentLength >= 0) entry.received = result.contentLength
                RpcResult.Ok(result.status, result.contentLength, CountingStream(result.body, entry))
            }
            RpcResult.Offline -> result.also { entry.result = "offline" }
            is RpcResult.Failed -> result.also { entry.result = "failed: ${result.reason.take(80)}" }
        }
    }

    override fun goOffline() {
        synchronized(lock) {
            epoch++
            grant = null
            _state.value = NetworkState.Offline
        }
        transport.closeAll()
    }

    private companion object {
        const val MAX_RECORDS = 1000
    }
}

/** Counts the bytes the wallet actually read, for the log row; the header's length may be absent. */
private class CountingStream(private val inner: java.io.InputStream, private val entry: NetworkLogEntry) : java.io.FilterInputStream(inner) {
    private var count = 0L

    override fun read(): Int = super.read().also { if (it >= 0) bump(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) bump(it.toLong()) }

    private fun bump(n: Long) {
        count += n
        entry.received = count
    }
}
