package com.moneroid.core.wallet

/** Splits a list into numbered pages, counted from 0. An empty list has one empty page. */
public class Pages<T>(private val rows: List<T>, private val size: Int) {
    init { require(size > 0) { "page size" } }

    public val count: Int = maxOf(1, (rows.size + size - 1) / size)

    /** The nearest existing page, so a number stays valid when the list shrinks. */
    public fun nearest(page: Int): Int = page.coerceIn(0, count - 1)

    public fun rows(page: Int): List<T> = nearest(page).let { rows.subList(it * size, minOf(rows.size, (it + 1) * size)) }
}
