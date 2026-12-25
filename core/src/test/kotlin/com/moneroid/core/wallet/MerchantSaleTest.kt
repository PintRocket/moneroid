package com.moneroid.core.wallet

import org.junit.Test
import org.junit.Assert.assertEquals

class MerchantSaleTest {
    @Test fun paymentsAddUpAndTheLeastConfirmedOneCounts() {
        val p = MerchantSale.Payment(600, pending = false, height = 100)
        assertEquals(MerchantSale.State.Waiting, MerchantSale.state(1000, emptyList(), 110))
        assertEquals(MerchantSale.State.Partial(600, false), MerchantSale.state(1000, listOf(p), 110))
        val inPool = MerchantSale.Payment(400, pending = true, height = 0)
        assertEquals(MerchantSale.State.Paid(1000, 0), MerchantSale.state(1000, listOf(p, inPool), 110))
        assertEquals(MerchantSale.State.Paid(600, 10), MerchantSale.state(0, listOf(p), 110))
    }
}
