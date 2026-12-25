package com.moneroid.app.wallet

import com.moneroid.core.wallet.Amount
import com.moneroid.core.wallet.Format
import com.moneroid.core.wallet.TxStatus
import com.moneroid.wallet.ipc.WalletTx
import java.io.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal enum class TxDirection { ANY, RECEIVED, SENT }

/** PENDING: in the pool, under 10 confirmations or held by an unlock time. */
internal enum class TxState { ANY, PENDING, CONFIRMED, FAILED }

internal enum class TxPeriod { ANY, WEEK, MONTH, YEAR, CUSTOM }

/** What can be filtered by; each group counts as one filter, however many values it has. */
internal enum class FilterGroup { DIRECTION, STATE, PERIOD, AMOUNT }

/**
 * The transaction list's filter and search. Groups are combined with "and". Amounts are kept as
 * typed; one that can't be read is ignored until it can ([Serializable] to survive a rotation).
 */
internal data class TransactionFilter(
    val query: String = "",
    val direction: TxDirection = TxDirection.ANY,
    val state: TxState = TxState.ANY,
    val period: TxPeriod = TxPeriod.ANY,
    /** Used with [TxPeriod.CUSTOM]; both days are included, null is open. */
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val minText: String = "",
    val maxText: String = "",
) : Serializable {
    val min: Long? get() = Amount.parseXmr(minText)
    val max: Long? get() = Amount.parseXmr(maxText)

    /** The groups that leave something out, in the order they are shown. The search isn't one. */
    val active: List<FilterGroup>
        get() = buildList {
            if (direction != TxDirection.ANY) add(FilterGroup.DIRECTION)
            if (state != TxState.ANY) add(FilterGroup.STATE)
            if (period != TxPeriod.ANY && !(period == TxPeriod.CUSTOM && from == null && to == null)) add(FilterGroup.PERIOD)
            if (min != null || max != null) add(FilterGroup.AMOUNT)
        }

    fun without(group: FilterGroup): TransactionFilter = when (group) {
        FilterGroup.DIRECTION -> copy(direction = TxDirection.ANY)
        FilterGroup.STATE -> copy(state = TxState.ANY)
        FilterGroup.PERIOD -> copy(period = TxPeriod.ANY, from = null, to = null)
        FilterGroup.AMOUNT -> copy(minText = "", maxText = "")
    }

    /** No filters; the search stays. */
    fun cleared(): TransactionFilter = TransactionFilter(query = query)

    fun apply(rows: List<WalletTx>, walletHeight: Long, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): List<WalletTx> {
        val (first, last) = days(today)
        val q = query.trim()
        val low = min
        val high = max
        return rows.filter { t ->
            matchesDirection(t) && matchesState(t.status(walletHeight)) &&
                (low == null || t.amount >= low) && (high == null || t.amount <= high) &&
                matchesDay(t, first, last, zone) && matchesText(t, q)
        }
    }

    private fun days(today: LocalDate): Pair<LocalDate?, LocalDate?> = when (period) {
        TxPeriod.ANY -> null to null
        TxPeriod.WEEK -> today.minusDays(6) to null // today and the six days before
        TxPeriod.MONTH -> today.minusDays(29) to null
        TxPeriod.YEAR -> today.withDayOfYear(1) to null
        TxPeriod.CUSTOM -> from to to
    }

    private fun matchesDirection(t: WalletTx) = when (direction) {
        TxDirection.ANY -> true
        TxDirection.RECEIVED -> t.incoming
        TxDirection.SENT -> !t.incoming
    }

    private fun matchesState(s: TxStatus): Boolean {
        val confirmed = s is TxStatus.Unlocked || (s is TxStatus.Confirmed && s.confirmations >= TxStatus.SPENDABLE_AGE)
        return when (state) {
            TxState.ANY -> true
            TxState.PENDING -> !confirmed && s !is TxStatus.Failed
            TxState.CONFIRMED -> confirmed
            TxState.FAILED -> s is TxStatus.Failed
        }
    }

    private fun matchesDay(t: WalletTx, first: LocalDate?, last: LocalDate?, zone: ZoneId): Boolean {
        if (first == null && last == null) return true
        if (t.timestamp <= 0) return false // no date known
        val day = Instant.ofEpochSecond(t.timestamp).atZone(zone).toLocalDate()
        return (first == null || day >= first) && (last == null || day <= last)
    }

    /** As Monero GUI: ID, address, note, amount or block height; also the payment ID. */
    private fun matchesText(t: WalletTx, q: String): Boolean {
        if (q.isEmpty()) return true
        val fields = listOf(t.txid, t.note, t.paymentId, Format.xmrFull(t.amount), t.height.toString()) + t.destinationAddresses
        return fields.any { it.contains(q, ignoreCase = true) }
    }
}
