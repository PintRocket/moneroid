package com.moneroid.core.wallet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiveLogicTest {
    @Test fun parsesXmrAmounts() {
        assertEquals(1_250_000_000_000L, Amount.parseXmr("1.25"))
        assertEquals(1_250_000_000_000L, Amount.parseXmr(" 1,25 "))
        assertEquals(500_000_000_000L, Amount.parseXmr(".5"))
        assertEquals(1L, Amount.parseXmr("0.000000000001"))
        assertEquals(0L, Amount.parseXmr("0"))
        assertEquals(18_000_000_000_000_000L, Amount.parseXmr("18000"))
        for (bad in listOf("", ".", "-1", "1e3", "1.2.3", "1 000", "0.0000000000001", "9300000", "abc")) {
            assertNull(bad, Amount.parseXmr(bad))
        }
    }

    @Test fun statusFollowsWallet2() {
        fun s(incoming: Boolean = true, pending: Boolean = false, failed: Boolean = false, unlocked: Boolean = false, h: Long = 100) =
            TxStatus.of(incoming, pending, failed, unlocked, h, walletHeight = 103)
        assertEquals(TxStatus.Pending, s(pending = true, h = 0))
        assertEquals(TxStatus.Failed, s(incoming = false, pending = true, failed = true))
        assertEquals(TxStatus.Locked(3), s())
        assertEquals(TxStatus.TimeLocked, s(h = 50))
        assertEquals(TxStatus.Unlocked, s(unlocked = true, h = 50))
        assertEquals(TxStatus.Confirmed(3), s(incoming = false, unlocked = true))
        assertEquals(0L, TxStatus.confirmations(100, 100))
    }

    @Test fun listShowsConfirmationsUpTo999() {
        val shown = listOf(0L, 1L, 9L, 10L, 999L, 1000L).map(TxStatus::shortConfirmations)
        assertEquals(listOf("0/10", "1/10", "9/10", "10", "999", null), shown)
    }
}
