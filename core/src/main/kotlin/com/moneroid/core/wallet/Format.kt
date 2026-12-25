package com.moneroid.core.wallet

import java.math.BigDecimal
import java.math.RoundingMode

/** Display formats from docs/UI.md. Amounts are atomic units (1 XMR = 10^12). */
public object Format {
    public const val ATOMIC_DIGITS: Int = 12

    /** Truncated, never rounded up: "0.00" for 0.009 XMR. Account list and balance. */
    public fun xmr(atomic: Long, decimals: Int = 2): String {
        require(decimals in 0..ATOMIC_DIGITS)
        return BigDecimal(java.lang.Long.toUnsignedString(atomic))
            .movePointLeft(ATOMIC_DIGITS)
            .setScale(decimals, RoundingMode.DOWN)
            .toPlainString()
    }

    /** All 12 decimals, trailing zeros kept to 2 places: "Show full balance". */
    public fun xmrFull(atomic: Long): String {
        val s = xmr(atomic, ATOMIC_DIGITS)
        val dot = s.indexOf('.')
        var end = s.length
        while (end > dot + 3 && s[end - 1] == '0') end--
        return s.substring(0, end)
    }

    /**
     * Thousands grouped with ',' and '.' for decimals, truncated like [xmr]:
     * "123,456.78999" (Home, 5 places), "123,456.78" (Accounts, 2). Always '.' as the decimal
     * point, the same as amount entry, whatever the language.
     */
    public fun xmrGrouped(atomic: Long, decimals: Int = 5): String = group(xmr(atomic, decimals))

    /** [xmrFull] with grouping: "123,456.78999" for the tooltip and details. */
    public fun xmrFullGrouped(atomic: Long): String = group(xmrFull(atomic))

    private fun group(plain: String): String {
        val dot = plain.indexOf('.').let { if (it < 0) plain.length else it }
        val int = plain.substring(0, dot)
        val grouped = StringBuilder()
        for ((i, ch) in int.withIndex()) {
            if (i > 0 && (int.length - i) % 3 == 0) grouped.append(',')
            grouped.append(ch)
        }
        return grouped.toString() + plain.substring(dot)
    }

    /** "123c...eFag": first and last 4 characters. */
    public fun shortAddress(address: String): String =
        if (address.length <= 11) address else address.take(4) + "..." + address.takeLast(4)
}
