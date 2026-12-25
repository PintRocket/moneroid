package com.moneroid.network

import java.io.IOException
import java.net.SocketException

/**
 * What the network log says about a failed request. Java reports a proxy that isn't running and
 * a proxy that refused the node both as a bare SocketException, so those are told apart here.
 * Other messages can hold this phone's address: only their error code (ECONNRESET…) is kept.
 */
internal fun failureReason(e: IOException, viaProxy: Boolean): String {
    val name = e.javaClass.simpleName
    if (e !is SocketException) return name
    val message = e.message.orEmpty()
    return when {
        viaProxy && "SOCKS" in message -> "proxy refused the node ($message)"
        viaProxy && ("ECONNREFUSED" in message || "Connection refused" in message) -> "proxy not reachable, is Orbot running?"
        else -> ERROR_CODE.find(message)?.let { "$name ${it.value}" } ?: name
    }
}

private val ERROR_CODE = Regex("\\bE[A-Z]{4,}\\b|Connection reset")
