package com.moneroid.wallet.service

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryCodecTest {
    private data class Row(
        val txid: String, val flags: Int, val amount: Long, val height: Long, val time: Long,
        val sub: Int, val dests: List<Pair<String, Long>> = emptyList(),
    )

    private fun DataOutputStream.bytes(s: String) = s.toByteArray().let { writeInt(it.size); write(it) }

    private fun encode(vararg rows: Row): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeLong(1234)
            writeInt(rows.size)
            for (r in rows) {
                bytes(r.txid); writeByte(r.flags)
                writeLong(r.amount); writeLong(0); writeLong(r.height); writeLong(r.time); writeLong(0)
                writeInt(0)
                writeInt(1); writeInt(r.sub)
                bytes(""); bytes("note")
                writeInt(r.dests.size)
                for ((a, v) in r.dests) { bytes(a); writeLong(v) }
            }
        }
        return out.toByteArray()
    }

    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)

    @Test fun mergesSubaddressRowsAndSortsNewestFirst() {
        val IN = 1; val PENDING = 2; val UNLOCKED = 16
        val rows = HistoryCodec.decode(
            encode(
                Row(a, IN or UNLOCKED, 100, 10, 1000, 2),
                Row(b, 0, 7, 20, 2000, 0, listOf("5dest" to 7L)),
                Row(a, IN, 50, 10, 1000, 1), // same tx, another of our subaddresses, still locked
                Row(c, IN or PENDING, 3, 0, 500, 4),
            ),
        )!!
        val list = History.mergeAndSort(rows)
        assertEquals(listOf(c, b, a), list.map { it.txid }) // pending first, then by height
        val merged = list[2]
        assertEquals(150, merged.amount)
        assertArrayEquals(intArrayOf(1, 2), merged.subaddresses)
        assertFalse(merged.unlocked) // one of its outputs is still locked
        assertEquals("5dest", list[1].destinationAddresses.single())
        assertEquals("note", list[1].note)
    }

    @Test fun paymentToOwnSubaddressKeepsBothRows() {
        val rows = HistoryCodec.decode(encode(Row(a, 0, 5, 10, 1000, 0, listOf("8own" to 5L)), Row(a, 1, 5, 10, 1000, 3)))!!
        val list = History.mergeAndSort(rows)
        assertEquals(setOf(true, false), list.map { it.incoming }.toSet())
        assertArrayEquals(intArrayOf(3), list.single { it.incoming }.subaddresses)
    }

    @Test fun damagedDataFailsClosed() {
        val good = encode(Row(a, 1, 1, 1, 1, 0))
        assertNull(HistoryCodec.decode(good.copyOf(good.size - 1)))
        assertNull(HistoryCodec.decode(good + 0))
        assertNull(SubaddressCodec.decode(byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2))) // used flag 2
    }
}
