package com.moneroid.core.wallet

import com.moneroid.core.wallet.SendRules.Dest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SendRulesTest {
    @Test fun proposalMustPayWhatWasAsked() {
        val asked = listOf(Dest("5a", 10), Dest("5b", 5))
        assertTrue(SendRules.proposalMatches(asked, listOf(Dest("5b", 5), Dest("5a", 10)), false))
        assertTrue(SendRules.proposalMatches(asked, listOf(Dest("5a", 4), Dest("5a", 6), Dest("5b", 5)), false)) // split
        assertFalse(SendRules.proposalMatches(asked, listOf(Dest("5a", 10), Dest("5c", 5)), false)) // other address
        assertFalse(SendRules.proposalMatches(asked, listOf(Dest("5a", 10), Dest("5b", 6)), false)) // other amount
        assertFalse(SendRules.proposalMatches(asked, listOf(Dest("5a", 10)), false)) // missing one
        assertTrue(SendRules.proposalMatches(listOf(Dest("5a", 0)), listOf(Dest("5a", 7), Dest("5a", 3)), true))
        assertFalse(SendRules.proposalMatches(listOf(Dest("5a", 0)), listOf(Dest("5a", 7), Dest("5x", 3)), true))
    }

    @Test fun feeIsComparedWithWhatThePriorityCanCost() {
        val weight = 2200L
        for ((priority, perByte) in listOf(1 to 20_000L, 2 to 80_000L, 3 to 320_000L, 4 to 4_000_000L)) {
            assertFalse(SendRules.feeIsHigh(perByte * weight, weight, priority))
            assertFalse(SendRules.feeIsHigh(3 * perByte * weight, weight, priority))
            assertTrue(SendRules.feeIsHigh(3 * perByte * weight + 1, weight, priority))
        }
        for (normal in listOf(0, null)) {
            assertFalse(SendRules.feeIsHigh(3 * 80_000L * weight, weight, normal))
            assertTrue(SendRules.feeIsHigh(320_000L * weight, weight, normal))
        }
        assertTrue(SendRules.feeIsHigh(Long.MAX_VALUE, Long.MAX_VALUE, 4)) // no overflow
    }

    @Test fun duplicatesAndPaymentIds() {
        assertEquals(setOf("5a"), SendRules.duplicates(listOf("5a", " 5a", "5b", "")))
        assertTrue(SendRules.tooManyIntegrated(listOf(true, false, true)))
        assertFalse(SendRules.tooManyIntegrated(listOf(true, false)))
    }
}
