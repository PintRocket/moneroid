package com.moneroid.core.wallet

import org.junit.Assert.assertEquals
import org.junit.Test

class PagesTest {
    @Test fun everyRowIsOnExactlyOnePage() {
        for (n in listOf(1, 9, 10, 11, 25)) {
            val p = Pages((1..n).toList(), 10)
            assertEquals((1..n).toList(), (0 until p.count).flatMap { p.rows(it) })
        }
        assertEquals(1, Pages((1..10).toList(), 10).count)
        assertEquals(2, Pages((1..11).toList(), 10).count)
    }

    @Test fun emptyListIsOneEmptyPage() {
        val p = Pages(emptyList<Int>(), 10)
        assertEquals(1, p.count)
        assertEquals(emptyList<Int>(), p.rows(0))
    }

    @Test fun aPageThatIsGoneBecomesTheLastOne() {
        val p = Pages((1..11).toList(), 10)
        assertEquals(listOf(11), p.rows(7))
        assertEquals(0, p.nearest(-1))
    }
}
