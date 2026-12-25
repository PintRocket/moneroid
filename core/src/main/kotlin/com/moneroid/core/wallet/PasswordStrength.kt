package com.moneroid.core.wallet

import kotlin.math.ln

/**
 * A rough strength estimate for the strength meter. It warns and never
 * blocks. This is a heuristic, not a guarantee: it can't see dictionary words or reused
 * passwords, so the UI calls it an estimate.
 *
 * A wallet file's password is the only barrier
 * for someone who copies the file off the device after it was exported, or who can run
 * code as this app. wallet2 hashes passwords with one round of its slow hash (CryptoNight
 * variant, kdf_rounds = 1): fast enough that a PIN falls in minutes offline.
 */
public object PasswordStrength {
    public enum class Level { EMPTY, PIN, WEAK, FAIR, STRONG }

    public fun assess(password: CharArray): Level {
        if (password.isEmpty()) return Level.EMPTY
        if (password.all { it in '0'..'9' }) return Level.PIN
        val bits = estimateBits(password)
        return when {
            bits < 45 -> Level.WEAK
            bits < 70 -> Level.FAIR
            else -> Level.STRONG
        }
    }

    /** Length times log2 of the character classes used, minus repeats and sequences. */
    public fun estimateBits(password: CharArray): Double {
        var pool = 0
        if (password.any { it in 'a'..'z' }) pool += 26
        if (password.any { it in 'A'..'Z' }) pool += 26
        if (password.any { it in '0'..'9' }) pool += 10
        if (password.any { it == ' ' }) pool += 1
        if (password.any { !it.isLetterOrDigit() && it != ' ' }) pool += 33
        if (password.any { it.code > 127 }) pool += 100
        // Characters that repeat or continue a run (aaa, abc, 123) add almost nothing.
        var effective = 0.0
        for (i in password.indices) {
            val prev = if (i > 0) password[i - 1].code else -10
            val d = password[i].code - prev
            effective += if (d == 0 || d == 1 || d == -1) 0.25 else 1.0
        }
        return effective * ln(pool.toDouble().coerceAtLeast(2.0)) / ln(2.0)
    }

    /** Whether the UI should show a warning before the user can continue. */
    public fun shouldWarn(level: Level): Boolean = level != Level.STRONG && level != Level.FAIR
}
