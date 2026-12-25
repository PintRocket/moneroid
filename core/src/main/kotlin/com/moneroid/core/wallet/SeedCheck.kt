package com.moneroid.core.wallet

import java.util.Random

/**
 * The backup check after a new wallet's seed is shown: the user
 * types 3 words picked at random.
 */
public object SeedCheck {
    public const val WORDS_TO_CHECK: Int = 3

    /** Distinct 0-based positions, ascending. */
    public fun pickPositions(wordCount: Int, random: Random): List<Int> {
        require(wordCount >= WORDS_TO_CHECK)
        val picked = sortedSetOf<Int>()
        while (picked.size < WORDS_TO_CHECK) picked += random.nextInt(wordCount)
        return picked.toList()
    }

    /** Case-insensitive, ignores surrounding spaces. */
    public fun matches(expected: String, typed: String): Boolean =
        expected.trim().lowercase() == typed.trim().lowercase() && typed.isNotBlank()
}
