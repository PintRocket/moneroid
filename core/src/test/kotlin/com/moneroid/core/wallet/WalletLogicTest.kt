package com.moneroid.core.wallet

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletLogicTest {
    @Test fun attemptDelays() {
        assertEquals(listOf(0L, 0, 0, 0, 0, 0, 30, 60, 120, 240, 480, 960, 1920, 3600, 3600),
            (0..14).map(AttemptPolicy::delaySeconds))
        assertEquals(3600L, AttemptPolicy.delaySeconds(Int.MAX_VALUE))
    }

    @Test fun passwordLevels() {
        fun l(s: String) = PasswordStrength.assess(s.toCharArray())
        assertEquals(PasswordStrength.Level.EMPTY, l(""))
        assertEquals(PasswordStrength.Level.PIN, l("123456"))
        assertEquals(PasswordStrength.Level.PIN, l("8302749165837204"))
        assertEquals(PasswordStrength.Level.WEAK, l("password"))
        assertEquals(PasswordStrength.Level.WEAK, l("aaaaaaaaaaaaaaaaaaaa"))
        assertEquals(PasswordStrength.Level.WEAK, l("abcdefghijklmnop"))
        assertEquals(PasswordStrength.Level.STRONG, l("correct horse battery staple"))
        assertTrue(PasswordStrength.shouldWarn(PasswordStrength.Level.PIN))
        assertFalse(PasswordStrength.shouldWarn(PasswordStrength.Level.STRONG))
    }

    @Test fun seedCheckPicksThreeDistinctPositions() {
        val r = Random(1)
        repeat(1000) {
            val p = SeedCheck.pickPositions(25, r)
            assertEquals(3, p.toSet().size)
            assertTrue(p.all { it in 0 until 25 })
            assertEquals(p.sorted(), p)
        }
        assertTrue(SeedCheck.matches("velvet", " Velvet "))
        assertFalse(SeedCheck.matches("velvet", "velvt"))
        assertFalse(SeedCheck.matches("", " "))
    }

    @Test fun amountsTruncate() {
        assertEquals("0.00", Format.xmr(9_999_999_999)) // 0.009999999999
        assertEquals("1.23", Format.xmr(1_239_000_000_000))
        assertEquals("1.239", Format.xmrFull(1_239_000_000_000))
        assertEquals("0.00", Format.xmrFull(0))
        assertEquals("0.000000000001", Format.xmrFull(1))
        assertEquals("123,456.78999", Format.xmrGrouped(123_456_789_990_000_000))
        assertEquals("123,456.78", Format.xmrGrouped(123_456_789_990_000_000, 2))
        assertEquals("123,456.78999", Format.xmrFullGrouped(123_456_789_990_000_000))
        assertEquals("999.00000", Format.xmrGrouped(999_000_000_000_000))
        assertEquals("1,000.00", Format.xmrGrouped(1_000_000_000_000_000, 2))
        assertEquals("0.00000", Format.xmrGrouped(0))
        assertEquals("18446744.07", Format.xmr(-1)) // uint64 max from wallet2
    }

    @Test fun shortAddress() {
        // From upstream tests/functional_tests/validate_address.py.
        assertEquals("53te...DSzB",
            Format.shortAddress("53teqCAESLxeJ1REzGMAat1ZeHvuajvDiXqboEocPaDRRmqWoVPzy46GLo866qRFjbNhfkNckyhST3WEvBviDwpUDd7DSzB"))
    }
}
