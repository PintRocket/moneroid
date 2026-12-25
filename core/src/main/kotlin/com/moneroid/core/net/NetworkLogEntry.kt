package com.moneroid.core.net

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * One row of the network log (docs/CONSENT.md "Network log"): every request the gateway let
 * through. Kept in memory only, never leaves the device. [received] and [result] are filled
 * in when the request ends.
 */
public class NetworkLogEntry(
    public val timeMillis: Long,
    public val endpoint: Endpoint,
    public val path: String,
    public val sent: Int,
) {
    @Volatile public var received: Long = -1
    @Volatile public var result: String = "pending"

    /**
     * Plain text, one line:
     * `2030-01-31 09:12:04 dest=my-node.onion:38081 via=tor rpc=/getblocks.bin sent=120 bytes=2202009 result=ok`.
     */
    public fun line(zone: ZoneId = ZoneId.systemDefault()): String =
        FORMAT.withZone(zone).format(Instant.ofEpochMilli(timeMillis)) +
            " dest=${endpoint.urlHost}:${endpoint.port} via=${endpoint.transport.name.lowercase()}" +
            " rpc=$path sent=$sent bytes=${if (received < 0) "?" else received.toString()} result=$result"

    private companion object {
        val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
