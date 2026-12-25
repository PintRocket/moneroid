package com.moneroid.core.wallet

/** docs/UI.md "Send rules" and the review check. */
public object SendRules {
    public data class Dest(val address: String, val amount: Long)

    /**
     * The most a byte costs per priority (Low, Normal, High, Highest) at Monero's fixed block
     * reward and smallest block limit: get_dynamic_base_fee_estimate_2021_scaling in
     * blockchain.cpp. Larger blocks only lower it.
     */
    private val MAX_FEE_PER_BYTE = longArrayOf(20_000, 80_000, 320_000, 4_000_000)
    private const val NORMAL = 2
    private const val MAX_WEIGHT = 150_000L // wallet2 builds no larger transaction

    /** How many times the usual fee is unusually high. */
    public const val HIGH_FEE_FACTOR: Int = 3

    /**
     * Whether a transaction's fee is more than [HIGH_FEE_FACTOR] times what [priority] (1 to 4)
     * can cost. The node suggests the fee, so it is not compared with anything from the node.
     * Auto (0), which uses Low or Normal, and an unknown priority (null) count as Normal.
     */
    public fun feeIsHigh(fee: Long, weight: Long, priority: Int?): Boolean {
        val perByte = MAX_FEE_PER_BYTE[(if (priority == null || priority == 0) NORMAL else priority).coerceIn(1, MAX_FEE_PER_BYTE.size) - 1]
        return fee > HIGH_FEE_FACTOR * perByte * weight.coerceIn(0, MAX_WEIGHT)
    }

    /** Addresses entered more than once (warned about, not blocked). */
    public fun duplicates(addresses: List<String>): Set<String> =
        addresses.map { it.trim() }.filter { it.isNotEmpty() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    /** wallet_api's rule, which wallet2 doesn't enforce: one payment ID per transaction. */
    public fun tooManyIntegrated(integrated: List<Boolean>): Boolean = integrated.count { it } > 1

    /**
     * The review check: what wallet2 built pays exactly what was asked, per address
     * (totals, since wallet2 may split one payment over several transactions). For
     * sweep-all, every output goes to the one requested address.
     */
    public fun proposalMatches(requested: List<Dest>, proposed: List<Dest>, sweepAll: Boolean): Boolean {
        if (proposed.isEmpty() || proposed.any { it.amount <= 0 }) return false
        if (sweepAll) return requested.size == 1 && proposed.all { it.address == requested[0].address }
        fun totals(d: List<Dest>): Map<String, Long>? {
            val m = HashMap<String, Long>()
            for (x in d) {
                val sum = (m[x.address] ?: 0L) + x.amount
                if (sum < 0) return null // overflow
                m[x.address] = sum
            }
            return m
        }
        val r = totals(requested) ?: return false
        return r == totals(proposed)
    }
}
