package com.moneroid.core.wallet

import java.math.BigDecimal

/** Amount input (Receive › Payment request, later Send). */
public object Amount {
    /** Largest amount a monero: URI or a transaction can carry: 2^63-1 atomic units here (we store signed longs). */
    private val MAX = BigDecimal(Long.MAX_VALUE)

    /**
     * "1.25" → 1_250_000_000_000. Digits with at most one '.' or ',' and at most 12
     * decimals; no sign, exponent or grouping. Null if invalid; 0 is valid ("no amount").
     */
    public fun parseXmr(text: String): Long? {
        val s = text.trim().replace(',', '.')
        if (s.isEmpty() || s == ".") return null
        if (!s.all { it in '0'..'9' || it == '.' } || s.count { it == '.' } > 1) return null
        val dot = s.indexOf('.')
        if (dot >= 0 && s.length - dot - 1 > Format.ATOMIC_DIGITS) return null
        val atomic = BigDecimal(if (s.startsWith('.')) "0$s" else s).movePointRight(Format.ATOMIC_DIGITS)
        return if (atomic > MAX) null else atomic.longValueExact()
    }
}

/** What the transaction list and details show as status (docs/UI.md "Transaction details"). */
public sealed interface TxStatus {
    public data object Pending : TxStatus
    public data object Failed : TxStatus
    /** Incoming, under the 10-confirmation spend age. */
    public data class Locked(val confirmations: Long) : TxStatus
    /** Incoming, 10+ confirmations but a non-standard unlock time still holds it. */
    public data object TimeLocked : TxStatus
    public data object Unlocked : TxStatus
    /** Outgoing, mined. */
    public data class Confirmed(val confirmations: Long) : TxStatus

    public companion object {
        /** CRYPTONOTE_DEFAULT_TX_SPENDABLE_AGE. */
        public const val SPENDABLE_AGE: Long = 10

        /** As wallet_api: walletHeight (blockchain size) minus the block height, never negative. */
        public fun confirmations(walletHeight: Long, height: Long): Long =
            if (height > 0 && walletHeight > height) walletHeight - height else 0

        private const val SHOWN_UP_TO = 999L

        /** In the transaction list: "3/10" until spendable, then "57", nothing from 1000 on. */
        public fun shortConfirmations(confirmations: Long): String? = when {
            confirmations < SPENDABLE_AGE -> "$confirmations/$SPENDABLE_AGE"
            confirmations <= SHOWN_UP_TO -> confirmations.toString()
            else -> null
        }

        public fun of(incoming: Boolean, pending: Boolean, failed: Boolean, unlocked: Boolean, height: Long, walletHeight: Long): TxStatus {
            if (failed) return Failed
            if (pending) return Pending
            val c = confirmations(walletHeight, height)
            if (!incoming) return Confirmed(c)
            if (unlocked) return Unlocked
            return if (c < SPENDABLE_AGE) Locked(c) else TimeLocked
        }
    }
}
