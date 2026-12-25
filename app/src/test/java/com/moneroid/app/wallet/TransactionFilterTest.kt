package com.moneroid.app.wallet

import com.moneroid.wallet.ipc.WalletTx
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionFilterTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2026, 12, 23)
    private val height = 1000L

    private fun tx(id: String, incoming: Boolean, xmr: Double, day: LocalDate?, block: Long = 500, configure: WalletTx.() -> Unit = {}) = WalletTx().apply {
        txid = id
        this.incoming = incoming
        amount = (xmr * 1e12).toLong()
        height = block
        unlocked = incoming && this@TransactionFilterTest.height - block >= 10
        timestamp = day?.atStartOfDay(zone)?.toEpochSecond() ?: 0
        paymentId = ""
        note = ""
        destinationAddresses = emptyArray()
        configure()
    }

    private val rows = listOf(
        tx("aa", incoming = true, xmr = 1.0, day = today, block = 995),
        tx("bb", incoming = false, xmr = 0.5, day = LocalDate.of(2026, 12, 17)) { note = "Rent" },
        tx("cc", incoming = true, xmr = 20.0, day = LocalDate.of(2026, 12, 16)),
        tx("dd", incoming = false, xmr = 3.0, day = LocalDate.of(2025, 12, 31)),
        tx("ee", incoming = false, xmr = 2.0, day = null, block = 0) { failed = true },
    )

    private fun TransactionFilter.ids() = apply(rows, height, today, zone).joinToString("") { it.txid.take(1) }

    @Test fun eachGroupFilters() {
        assertEquals("abcde", TransactionFilter().ids())
        assertEquals("ac", TransactionFilter(direction = TxDirection.RECEIVED).ids())
        assertEquals("a", TransactionFilter(state = TxState.PENDING).ids())
        assertEquals("bcd", TransactionFilter(state = TxState.CONFIRMED).ids())
        assertEquals("e", TransactionFilter(state = TxState.FAILED).ids())
        assertEquals("ade", TransactionFilter(minText = "1", maxText = "3").ids())
        assertEquals("b", TransactionFilter(query = " rent ").ids())
    }

    @Test fun periodsIncludeTheirFirstAndLastDay() {
        assertEquals("ab", TransactionFilter(period = TxPeriod.WEEK).ids())
        assertEquals("abc", TransactionFilter(period = TxPeriod.YEAR).ids())
        assertEquals("bc", TransactionFilter(period = TxPeriod.CUSTOM, from = LocalDate.of(2026, 12, 16), to = LocalDate.of(2026, 12, 17)).ids())
    }

    @Test fun onlyWhatLeavesSomethingOutIsActive() {
        assertTrue(TransactionFilter(query = "x", period = TxPeriod.CUSTOM, minText = "abc").active.isEmpty())
        val f = TransactionFilter(query = "x", direction = TxDirection.SENT, state = TxState.CONFIRMED, minText = "1", maxText = "2")
        assertEquals(listOf(FilterGroup.DIRECTION, FilterGroup.STATE, FilterGroup.AMOUNT), f.active)
        assertEquals(listOf(FilterGroup.STATE, FilterGroup.AMOUNT), f.without(FilterGroup.DIRECTION).active)
        assertEquals(TransactionFilter(query = "x"), f.cleared())
    }
}
