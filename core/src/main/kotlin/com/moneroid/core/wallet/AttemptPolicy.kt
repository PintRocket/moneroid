package com.moneroid.core.wallet

/**
 * Delay before the next password attempt for one wallet, after [failures] failed attempts
 * in a row: attempts 1–5 free, then 30 s, doubling, capped at 1 h.
 * No automatic wipe.
 */
public object AttemptPolicy {
    public const val FREE_ATTEMPTS: Int = 5
    public const val FIRST_DELAY_SECONDS: Long = 30
    public const val MAX_DELAY_SECONDS: Long = 3600

    public fun delaySeconds(failures: Int): Long {
        if (failures <= FREE_ATTEMPTS) return 0
        val doublings = failures - FREE_ATTEMPTS - 1
        if (doublings >= 7) return MAX_DELAY_SECONDS // 30 * 2^7 > 3600; avoids overflow
        return minOf(FIRST_DELAY_SECONDS shl doublings, MAX_DELAY_SECONDS)
    }
}
