package com.moneroid.core.wallet

/** Sync percentage for the header icon and Settings › Node. */
public object SyncProgress {
    /**
     * Progress from [base] (the wallet's height when this sync started) to [daemon].
     * Heights are block counts (wallet2's blockchain size, the daemon's height). 100 only
     * when caught up; never 100 while blocks remain, so the check never shows early.
     */
    public fun percent(base: Long, wallet: Long, daemon: Long): Int {
        if (daemon <= 0 || wallet >= daemon) return 100
        val start = base.coerceIn(0, wallet)
        val span = daemon - start
        if (span <= 0) return 100
        return ((wallet - start) * 100 / span).toInt().coerceIn(0, 99)
    }

    public fun caughtUp(wallet: Long, daemon: Long): Boolean = daemon > 0 && wallet >= daemon

    /** Steps in a row without a new block, although the node claims more, that count as a node error. */
    public const val MAX_IDLE_STEPS: Int = 3

    /**
     * Idle steps in a row, after a step from height [before] to [after] that fetched [fetched]
     * blocks. A node that only claims a greater height must not keep a wallet "syncing", and
     * so unlocked in the background, for ever.
     */
    public fun idleSteps(previous: Int, before: Long, after: Long, fetched: Long): Int =
        if (fetched > 0 || after > before) 0 else previous + 1
}
