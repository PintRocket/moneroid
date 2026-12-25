package com.moneroid.wallet.service

import com.moneroid.wallet.ipc.WalletCodes
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultisigCodecTest {
    private fun buf(block: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()
    private fun DataOutputStream.bytes(s: String) = s.toByteArray().let { writeInt(it.size); write(it) }
    private fun DataOutputStream.bytes(b: ByteArray) { writeInt(b.size); write(b) }

    @Test fun statusDecodesAndRejectsBadFlags() {
        val ok = buf { writeInt(WalletCodes.OK); write(byteArrayOf(1, 1, 0, 0, 0, 0)); writeInt(2); writeInt(3); writeInt(1); writeInt(3) }
        val s = MultisigCodec.status(ok)!!
        assertTrue(s.enabled && s.multisig && !s.ready)
        assertEquals(2, s.threshold)
        assertEquals(3, s.roundsRequired)
        // A flag byte other than 0/1, or a threshold above the total, fails closed.
        assertNull(MultisigCodec.status(buf { writeInt(0); write(byteArrayOf(2, 0, 0, 0, 0, 0)); writeInt(0); writeInt(0); writeInt(0); writeInt(0) }))
        assertNull(MultisigCodec.status(buf { writeInt(0); write(byteArrayOf(1, 1, 1, 0, 0, 1)); writeInt(3); writeInt(2); writeInt(0); writeInt(0) }))
    }

    @Test fun txSummaryNestsTheSummaryWithTheSameStatus() {
        val summary = buf {
            writeInt(WalletCodes.OK); writeInt(1); writeLong(10); writeLong(1); writeLong(2); writeInt(16); writeInt(0); writeLong(0)
            writeInt(1); bytes("5dest"); writeLong(7); bytes(""); bytes(""); bytes("")
        }
        val reply = buf { writeInt(WalletCodes.OK); writeInt(1); writeInt(2); writeByte(0); bytes(summary) }
        val m = MultisigCodec.txSummary(reply)!!
        assertEquals(1, m.signers)
        assertEquals(7L, m.summary.destinationAmounts[0])
        val mismatch = buf { writeInt(WalletCodes.FILE_REJECTED); writeInt(1); writeInt(2); writeByte(0); bytes(summary) }
        assertNull(MultisigCodec.txSummary(mismatch))
    }

    @Test fun listEncodingMatchesTheNativeReader() {
        val b = ByteBuffer.wrap(MultisigCodec.list(listOf("ab".toByteArray(), "c".toByteArray())))
        assertEquals(2, b.int)
        assertEquals(2, b.int); b.get(ByteArray(2))
        assertEquals(1, b.int); b.get(ByteArray(1))
        assertTrue(!b.hasRemaining())
    }
}
