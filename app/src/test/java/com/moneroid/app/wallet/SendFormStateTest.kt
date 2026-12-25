package com.moneroid.app.wallet

import androidx.compose.runtime.saveable.SaverScope
import com.moneroid.core.wallet.SendRules
import com.moneroid.wallet.ipc.WalletCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SendFormStateTest {
    private val valid = WalletCodes.ADDRESS_VALID
    private val integrated = valid or WalletCodes.ADDRESS_INTEGRATED

    private fun form(vararg rows: Pair<String, String>) = SendFormState(rows[0].first).apply {
        amounts[0] = rows[0].second
        for ((address, amount) in rows.drop(1)) {
            addRow()
            addresses[addresses.lastIndex] = address
            amounts[amounts.lastIndex] = amount
        }
    }

    @Test fun okNeedsValidAddressAndAmount() {
        assertTrue(form("5a" to "0.5").ok(listOf(valid)))
        assertFalse(form("5a" to "0.5").ok(listOf(0)))
        assertFalse(form("5a" to "0.5").ok(emptyList())) // addresses not checked yet
        for (bad in listOf("", "0", "x")) assertFalse(bad, form("5a" to bad).ok(listOf(valid)))
    }

    @Test fun okAllowsOneIntegratedAddress() {
        val f = form("5a" to "1", "5b" to "1")
        assertTrue(f.ok(listOf(integrated, valid)))
        assertFalse(f.ok(listOf(integrated, integrated)))
    }

    @Test fun okLimitsDescriptionBytes() {
        val f = form("5a" to "1")
        f.description = "a".repeat(WalletCodes.MAX_NOTE_BYTES)
        assertTrue(f.ok(listOf(valid)))
        f.description = "ä".repeat(WalletCodes.MAX_NOTE_BYTES)
        assertFalse(f.ok(listOf(valid)))
    }

    @Test fun sweepIgnoresTypedAmount() {
        val f = form("5a" to "x").apply { sweepAll = true }
        assertTrue(f.ok(listOf(valid)))
        assertEquals(listOf(SendRules.Dest("5a", 0L)), f.dests())
    }

    @Test fun destsFollowRows() {
        val f = form(" 5a " to "1", "5b" to "0.000000000001")
        assertEquals(listOf(SendRules.Dest("5a", 1_000_000_000_000L), SendRules.Dest("5b", 1L)), f.dests())
        f.removeLastRow()
        assertEquals(1, f.dests().size)
    }

    @Test fun saverRestoresEverything() {
        val f = form("5a" to "1", "5b" to "2").apply {
            sweepAll = true
            priority = WalletCodes.PRIORITY_MAX
            description = "rent"
            descriptionOpen = true
            advancedOpen = true
        }
        val saved = with(SendFormState.Saver) { SaverScope { true }.save(f) }!!
        val r = SendFormState.Saver.restore(saved)!!
        assertEquals(f.addresses.toList(), r.addresses.toList())
        assertEquals(f.amounts.toList(), r.amounts.toList())
        assertEquals(listOf(true, WalletCodes.PRIORITY_MAX, "rent", true, true), listOf(r.sweepAll, r.priority, r.description, r.descriptionOpen, r.advancedOpen))
    }
}
