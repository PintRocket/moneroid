package com.moneroid.wallet.service

import com.moneroid.wallet.ipc.WalletCodes
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProofCodecTest {
    private fun buf(block: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()
    private fun DataOutputStream.bytes(s: String) = s.toByteArray().let { writeInt(it.size); write(it) }

    @Test fun secretKeepsTextOnlyForOkAndZeroesTheReply() {
        val reply = buf { writeInt(WalletCodes.OK); bytes("OutProofV2abc"); bytes("") }
        val r = ProofCodec.secret(reply)!!
        assertArrayEquals("OutProofV2abc".toByteArray(), r.text)
        assertTrue(reply.all { it == 0.toByte() })

        val failed = ProofCodec.secret(buf { writeInt(WalletCodes.PROOF_FAILED); bytes(""); bytes("Tx not found") })!!
        assertNull(failed.text)
        assertEquals("Tx not found", failed.error)
    }

    @Test fun detailsCarriesMissingKeyImages() {
        val reply = buf { writeInt(WalletCodes.OK); writeByte(1); writeByte(0); writeLong(42); bytes("5abc"); writeByte(1) }
        val d = ProofCodec.details(reply)!!
        assertTrue(d.watchOnly && d.missingKeyImages)
        assertEquals(42L, d.restoreHeight)
        // The v11 layout (no trailing flag) fails closed.
        assertNull(ProofCodec.details(buf { writeInt(WalletCodes.OK); writeByte(1); writeByte(0); writeLong(42); bytes("5abc") }))
    }

    @Test fun checkDecodesAndFailsClosed() {
        val ok = buf {
            writeInt(WalletCodes.OK); writeByte(1); writeLong(5); writeByte(0); writeLong(12)
            writeLong(0); writeLong(0); writeInt(1); writeByte(0); bytes("")
        }
        val c = ProofCodec.check(ok)!!
        assertTrue(c.good)
        assertEquals(5L, c.received)
        assertEquals(12L, c.confirmations)
        assertEquals(1, c.signatureType)
        assertNull(ProofCodec.check(ok + 0)) // trailing byte
        val badFlag = ok.copyOf().also { it[4] = 2 }
        assertNull(ProofCodec.check(badFlag))
    }
}
