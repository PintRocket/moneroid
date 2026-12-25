package com.moneroid.wallet.service

import com.moneroid.wallet.ipc.WalletCodes
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ColdCodecTest {
    private fun buf(block: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()
    private fun DataOutputStream.bytes(s: String) = s.toByteArray().let { writeInt(it.size); write(it) }
    private fun DataOutputStream.bytes(b: ByteArray) { writeInt(b.size); write(b) }

    private val txid = "ab".repeat(32)

    @Test fun resultDecodesAndFailsClosed() {
        val ok = buf { writeInt(WalletCodes.OK); writeLong(10); writeLong(2); writeLong(3); writeInt(1); bytes(txid); bytes("") }
        val r = ColdCodec.result(ok)!!
        assertEquals(10L, r.a)
        assertEquals(3L, r.c)
        assertArrayEquals(arrayOf(txid), r.txids)
        assertNull(ColdCodec.result(ok + 0))
        assertNull(ColdCodec.result(ok.copyOf(ok.size - 1)))
    }

    @Test fun summaryDecodesDestinations() {
        val ok = buf {
            writeInt(WalletCodes.OK); writeInt(1); writeLong(1000); writeLong(30); writeLong(470); writeInt(16); writeInt(1); writeLong(0)
            writeInt(1); bytes("5dest"); writeLong(500)
            bytes("5change"); bytes(""); bytes("")
        }
        val s = ColdCodec.summary(ok)!!
        assertArrayEquals(arrayOf("5dest"), s.destinationAddresses)
        assertEquals(500L, s.destinationAmounts[0])
        assertEquals("5change", s.changeAddress)
        // OK with no transactions is malformed.
        assertNull(ColdCodec.summary(ok.copyOf().also { it[7] = 0 }))
    }

    @Test fun loadedNestsTheProposal() {
        val proposal = buf {
            writeInt(WalletCodes.OK); writeLong(0); writeLong(0); writeInt(1)
            bytes(txid); writeLong(30); writeLong(2200); writeLong(500); writeInt(1); bytes("5dest"); writeLong(500)
        }
        val l = ColdCodec.loaded(buf { writeInt(WalletCodes.OK); bytes(""); bytes(proposal) })!!
        assertEquals(txid, l.proposal!!.txs[0].txid)

        val failed = buf { writeInt(WalletCodes.FILE_REJECTED); bytes("Not a signed transaction"); bytes(buf { writeInt(WalletCodes.FILE_REJECTED); writeLong(0); writeLong(0); writeInt(0) }) }
        val f = ColdCodec.loaded(failed)!!
        assertNull(f.proposal)
        assertEquals("Not a signed transaction", f.error)
        // Outer and inner status must agree.
        assertNull(ColdCodec.loaded(buf { writeInt(WalletCodes.OK); bytes(""); bytes(buf { writeInt(WalletCodes.FILE_REJECTED); writeLong(0); writeLong(0); writeInt(0) }) }))
    }
}
