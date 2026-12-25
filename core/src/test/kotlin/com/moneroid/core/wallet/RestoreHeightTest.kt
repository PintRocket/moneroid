package com.moneroid.core.wallet

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RestoreHeightTest {
    private val today = LocalDate.of(2026, 12, 19)
    private fun p(s: String, net: MoneroNetwork = MoneroNetwork.STAGENET) = RestoreHeight.parse(s, net, today)

    // Expected values: monero-gui's JS formula evaluated by hand (see the test's comment).
    @Test fun datesMatchGuiFormula() {
        // stagenet 2024-01-01 = 1704067200: floor(32000 + (1704067200-1520937818)/120) = 1558078,
        // minus 60000 rollback = 1498078, minus 21600 (month) = 1476478.
        assertEquals(1476478L, p("2024-01-01"))
        assertEquals(1476478L, p("20240101"))
        // mainnet 2020-12-25 = 1608854400: floor(1009827 + 150105742/120) = 2260708, minus 21600.
        assertEquals(2239108L, p("2020-12-25", MoneroNetwork.MAINNET))
        assertEquals(0L, p("2013-01-01"))
    }

    @Test fun numbersAndBadInput() {
        assertEquals(0L, p(""))
        assertEquals(1234567L, p("1234567"))
        assertEquals(30000000L, p("30000000")) // 8 digits, but year 3000 > today: a height
        assertNull(p("2024-13-01"))
        assertNull(p("12a"))
        assertNull(p("-5"))
    }
}
