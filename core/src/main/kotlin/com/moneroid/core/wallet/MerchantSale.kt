package com.moneroid.core.wallet

/**
 * Merchant view: one sale is one fresh subaddress and an amount. Its state comes
 * from the incoming rows of the history that pay that subaddress.
 */
public object MerchantSale {
    /** One incoming payment as the history shows it. */
    public data class Payment(val amount: Long, val pending: Boolean, val height: Long)

    public sealed interface State {
        public data object Waiting : State
        /** Something arrived, less than asked for (or still unconfirmed for an open amount). */
        public data class Partial(val received: Long, val pending: Boolean) : State
        /** At least the amount arrived. [confirmations] of the least confirmed payment; 0 = in the pool. */
        public data class Paid(val received: Long, val confirmations: Long) : State
    }

    /** [amount] 0 means any amount: the first payment counts as paid. */
    public fun state(amount: Long, payments: List<Payment>, walletHeight: Long): State {
        if (payments.isEmpty()) return State.Waiting
        var received = 0L
        for (p in payments) received = Math.addExact(received, p.amount)
        val anyPending = payments.any { it.pending }
        if (received < amount) return State.Partial(received, anyPending)
        val confirmations = payments.minOf { if (it.pending || it.height <= 0) 0L else maxOf(0L, walletHeight - it.height) }
        return State.Paid(received, confirmations)
    }
}
