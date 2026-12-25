package com.moneroid.wallet.service

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountCodecTest {
    private fun encode(vararg a: Triple<String, String, Long>): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(a.size)
            a.forEachIndexed { i, (label, addr, bal) ->
                writeInt(i)
                label.toByteArray().let { writeInt(it.size); write(it) }
                addr.toByteArray().let { writeInt(it.size); write(it) }
                writeLong(bal)
                writeLong(bal / 2)
            }
        }
        return out.toByteArray()
    }

    @Test fun decodesWhatNativeEncodes() {
        val r = AccountCodec.decode(encode(Triple("", "5abc", 1), Triple("Savings ü", "7def", -1)))!!
        assertEquals(2, r.size)
        assertEquals("Savings ü", r[1].label)
        assertEquals("7def", r[1].address)
        assertEquals(-1L, r[1].balance) // uint64 max stays as bits
        assertEquals(1, r[1].index)
    }

    @Test fun rejectsTruncatedOrTrailingBytes() {
        val good = encode(Triple("a", "b", 3))
        assertNull(AccountCodec.decode(good.copyOf(good.size - 1)))
        assertNull(AccountCodec.decode(good + 0))
        assertNull(AccountCodec.decode(byteArrayOf(0x7f, 0, 0, 0)))
    }
}
