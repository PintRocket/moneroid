package com.moneroid.core.net

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkLogEntryTest {
    @Test fun oneLinePlainText() {
        val e = NetworkLogEntry(1_766_135_524_000L, Endpoint("my-node.onion", 38081, Transport.TOR, tls = false), "/getblocks.bin", 120)
        e.received = 2_202_009
        e.result = "ok"
        assertEquals(
            "2025-12-19 09:12:04 dest=my-node.onion:38081 via=tor rpc=/getblocks.bin sent=120 bytes=2202009 result=ok",
            e.line(ZoneOffset.UTC),
        )
    }
}
