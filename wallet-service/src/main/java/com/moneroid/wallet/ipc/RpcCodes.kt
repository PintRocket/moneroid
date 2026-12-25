package com.moneroid.wallet.ipc

import com.moneroid.core.net.RpcRequest

object RpcCodes {
    const val DENIED = -1
    const val OFFLINE = -2
    const val FAILED = -3
    const val INVALID = -4
    const val NO_NODE = -5

    /**
     * Request bodies stay inline in the Binder call (hard cap 256 KB, reject larger).
     * The per-process Binder buffer (~1 MiB) is shared by every in-flight call, so this
     * stays well below it. Same value the gateway enforces.
     */
    const val MAX_REQUEST_BODY = RpcRequest.MAX_REQUEST_BYTES

    // Response size cap: enforced by the gateway (NetworkLimits.DEFAULT_MAX_RESPONSE_BYTES).
}
