package com.moneroid.core.net

import java.io.InputStream
import kotlinx.coroutines.flow.StateFlow

/** Why a connection is wanted. The UI maps each value to a localized string for the network log. */
public enum class Purpose { NODE_RPC }

/** Optional HTTP digest login for a node (monerod --rpc-login). */
public class NodeLogin(public val user: String, public val password: String) {
    init {
        require(user.isNotEmpty() && user.length <= 256 && password.length <= 256) { "login" }
        require(user.none { it == ':' || it.isISOControl() } && password.none { it.isISOControl() }) { "login" }
    }
}

/**
 * The node the user tapped, as the gateway needs it. Its TLS certificate is neither checked
 * nor stored (docs/CONSENT.md "Certificates").
 */
public class NodeTarget(
    public val endpoint: Endpoint,
    public val login: NodeLogin?,
) {
    init {
        // Matches network_security_config.xml: cleartext only where Tor encrypts end to end.
        require(endpoint.tls || endpoint.isOnion) { "plain HTTP is allowed only for .onion" }
    }
}

/**
 * Tor / SOCKS5 proxy (Orbot by default). [host] must be an IP literal, so the proxy's own
 * address never needs a DNS lookup.
 */
public class ProxyConfig(host: String, public val port: Int) {
    public val host: String = Ipv6.canonical(host) ?: host

    init {
        require(port in 1..65535) { "port" }
        require(Ipv6.canonical(host) != null || IPV4.matches(host)) { "proxy host must be an IP address" }
    }

    override fun equals(other: Any?): Boolean = other is ProxyConfig && other.host == host && other.port == port
    override fun hashCode(): Int = host.hashCode() * 31 + port
    override fun toString(): String = if (':' in host) "[$host]:$port" else "$host:$port"

    public companion object {
        // Declared before ORBOT: companion properties initialize in order.
        private val IPV4 = Regex("^(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])(\\.(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])){3}$")

        /** Orbot's SOCKS port. */
        public val ORBOT: ProxyConfig = ProxyConfig("127.0.0.1", 9050)
    }
}

public sealed interface NetworkState {
    /** Default at startup, and after Go offline, lock or exit. No sockets are open. */
    public data object Offline : NetworkState

    /** The user tapped this node: requests may go to it, and only to it. */
    public data class Online(val endpoint: Endpoint) : NetworkState
}

/**
 * A single JSON-RPC or binary-RPC call that wallet2 wants to make, as relayed from the
 * isolated process. It names no host: the gateway sends it to the node the user tapped.
 */
public class RpcRequest(
    public val method: String,
    public val path: String,
    public val contentType: String,
    public val body: ByteArray,
) {
    init {
        require(method == "POST" || method == "GET") { "method" }
        require(path.length <= 256 && PATH_REGEX.matches(path)) { "path" }
        require(contentType.length <= 64 && contentType.none { it.isISOControl() }) { "contentType" }
        require(body.size <= MAX_REQUEST_BYTES) { "body too large" }
    }

    public companion object {
        /** Hard cap on request bodies (256 KB). Larger requests are rejected, never split. */
        public const val MAX_REQUEST_BYTES: Int = 256 * 1024
        private val PATH_REGEX = Regex("^/[A-Za-z0-9_./-]*$")
    }
}

public object NetworkLimits {
    /**
     * Cap on a response body, checked against Content-Length before any byte is read.
     * monerod answers getblocks.bin with at most 1000 blocks / 20000 transactions
     * (COMMAND_RPC_GET_BLOCKS_FAST_MAX_*); debug builds show the largest reply seen.
     */
    public const val DEFAULT_MAX_RESPONSE_BYTES: Long = 64L * 1024 * 1024
}

public sealed interface RpcResult {
    /**
     * The node answered. [body] yields exactly [contentLength] bytes, then EOF; an error
     * while reading (Go offline, broken connection) is an IOException. The receiver must
     * close it.
     */
    public class Ok(public val status: Int, public val contentLength: Long, public val body: InputStream) : RpcResult

    /** No node is connected (or Go offline happened while the request was starting). */
    public data object Offline : RpcResult

    /** The exchange failed; [reason] is for the log, never shown as-is. */
    public class Failed(public val reason: String) : RpcResult
}

/**
 * The only path to the network. Implemented in :network, which is the only module whose
 * bytecode may use networking APIs (enforced by the moneroid.policy build plugin).
 *
 * Consent (docs/CONSENT.md): the user tapping a node is the consent.
 * It covers that one node until [goOffline] or another [connect]; nothing is stored, and
 * nothing reconnects by itself.
 */
public interface NetworkGateway {
    public val state: StateFlow<NetworkState>

    /**
     * The user tapped [node]. Ends any earlier connection first (as [goOffline]), then
     * allows requests to exactly this node. Tor nodes go through [proxy], which must then
     * be set; there is no clearnet fallback.
     */
    public fun connect(node: NodeTarget, proxy: ProxyConfig?)

    /** Sends [request] to the connected node; [RpcResult.Offline] if there is none. */
    public suspend fun rpc(request: RpcRequest, purpose: Purpose): RpcResult

    /** Kill switch: closes every connection and every response stream; back to [NetworkState.Offline]. */
    public fun goOffline()

    /** The network log, oldest first (at most the last 1000 requests). */
    public fun networkLog(): List<NetworkLogEntry> = emptyList()

    /** Clears the network log. */
    public fun clearNetworkLog() {}

    /** Largest response body seen in this process, in bytes (for measuring the cap). */
    public val largestResponseBytes: Long
}
