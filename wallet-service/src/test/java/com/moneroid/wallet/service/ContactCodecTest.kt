package com.moneroid.wallet.service

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContactCodecTest {
    private fun encode(vararg rows: Pair<String, String>, extra: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(rows.size + extra)
            for ((n, a) in rows) for (s in listOf(n, a)) s.toByteArray().let { writeInt(it.size); write(it) }
        }
        return out.toByteArray()
    }

    @Test fun decodesRowsWithTheirIndex() {
        val list = ContactCodec.decode(encode("Alice" to "5aaa", "" to "7bbb"))!!
        assertEquals(listOf(0, 1), list.map { it.index })
        assertEquals(listOf("Alice", ""), list.map { it.name })
        assertEquals("7bbb", list[1].address)
    }

    @Test fun failsClosed() {
        assertNull(ContactCodec.decode(encode("Alice" to "5aaa", extra = 1))) // count larger than the rows
        assertNull(ContactCodec.decode(encode("Alice" to "5aaa") + 0)) // trailing byte
        assertNull(ContactCodec.decode(byteArrayOf(-1, -1, -1, -1))) // negative count
    }
}
