package com.moneroid.wallet.service

import com.moneroid.wallet.ipc.WalletCodes
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProposalCodecTest {
    private fun DataOutputStream.bytes(s: String) = s.toByteArray().let { writeInt(it.size); write(it) }

    private fun reply(status: Int, txs: Int, dests: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(status); writeLong(5); writeLong(9); writeInt(txs)
            repeat(txs) {
                bytes("a".repeat(64)); writeLong(30); writeLong(2200); writeLong(1000); writeInt(dests)
                repeat(dests) { bytes("5addr"); writeLong(1000) }
            }
        }
        return out.toByteArray()
    }

    @Test fun decodesSplitProposal() {
        val p = ProposalCodec.decode(reply(WalletCodes.OK, 2))!!
        assertEquals(2, p.txs.size)
        assertEquals("5addr", p.txs[1].destinationAddresses.single())
        assertEquals(30L, p.txs[0].fee)
        assertEquals(2200L, p.txs[0].weight)
        assertEquals(1000L, p.txs[0].amount)
    }

    @Test fun refusesInconsistentReplies() {
        assertNull(ProposalCodec.decode(reply(WalletCodes.OK, 0))) // OK needs a transaction
        assertNull(ProposalCodec.decode(reply(WalletCodes.NOT_ENOUGH_MONEY, 1))) // errors carry none
        assertNull(ProposalCodec.decode(reply(WalletCodes.OK, 1, dests = 0)))
        val good = reply(WalletCodes.OK, 1)
        assertNull(ProposalCodec.decode(good.copyOf(good.size - 1)))
        assertEquals(9L, ProposalCodec.decode(reply(WalletCodes.NOT_ENOUGH_MONEY, 0))!!.needed)
    }

    @Test fun requestRules() {
        val a = arrayOf("5a", "5b")
        assertNull(ProposalCodec.request(a, longArrayOf(1), false, 15)) // sizes differ
        assertNull(ProposalCodec.request(a, longArrayOf(1, 0), false, 15)) // zero amount
        assertNull(ProposalCodec.request(a, longArrayOf(1, 1), true, 15)) // sweep: one address
        assertNull(ProposalCodec.request(a, longArrayOf(1, 1), false, 1)) // over the limit
        assertEquals(4 + 2 * (4 + 2 + 8) + 4, ProposalCodec.request(a, longArrayOf(1, 2), false, 15)!!.size)
    }

    @Test fun requestInputs() {
        val a = arrayOf("5a")
        val key = "0f".repeat(32)
        assertEquals(4 + (4 + 2 + 8) + 4 + 2 * (4 + 32), ProposalCodec.request(a, longArrayOf(1), false, 15, arrayOf(key, key.uppercase()))!!.size)
        assertNull(ProposalCodec.request(a, longArrayOf(1), false, 15, arrayOf("0f".repeat(31)))) // short key
        assertNull(ProposalCodec.request(a, longArrayOf(1), false, 15, arrayOf("zz".repeat(32)))) // not hex
        assertNull(ProposalCodec.request(a, longArrayOf(1), false, 15, Array(WalletCodes.MAX_INPUTS + 1) { key }))
    }

    @Test fun outputsDecode() {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(1)
            writeInt(32); write(ByteArray(32) { it.toByte() })
            writeInt(64); write("ab".repeat(32).toByteArray())
            writeLong(5); writeLong(100); writeInt(2); writeByte(1); writeByte(0)
        }
        val bytes = out.toByteArray()
        val o = OutputCodec.decode(bytes)!!.single()
        assertEquals("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f", o.publicKey)
        assertEquals(5L, o.amount)
        assertEquals(2, o.subaddress)
        assertEquals(true, o.unlocked)
        assertEquals(false, o.frozen)
        assertNull(OutputCodec.decode(bytes.copyOf(bytes.size - 1)))
        assertNull(OutputCodec.decode(bytes.copyOf().also { it[it.size - 1] = 2 })) // bad flag
    }
}
