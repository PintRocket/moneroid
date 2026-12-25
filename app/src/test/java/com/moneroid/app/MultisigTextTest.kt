package com.moneroid.app

import com.moneroid.app.wallet.MultisigText
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultisigTextTest {
    @Test fun pastedMessagesLoseWhitespaceAndEncodeAsAList() {
        val msg = "MultisigxV2R1" + "a".repeat(40)
        assertTrue(MultisigText.looksLikeKexMessage(" ${msg.take(20)}\n${msg.drop(20)} "))
        assertFalse(MultisigText.looksLikeKexMessage("4abc"))
        val b = ByteBuffer.wrap(MultisigText.encode(listOf("$msg\n", "x y")))
        assertEquals(2, b.int)
        assertEquals(msg.length, b.int); b.position(b.position() + msg.length)
        assertEquals(2, b.int); assertEquals('x'.code.toByte(), b.get()); assertEquals('y'.code.toByte(), b.get())
        assertFalse(b.hasRemaining())
    }

    @Test fun kexReplySplitsIntoThisAndPreviousRound() {
        assertEquals("a" to "b", MultisigText.splitKexReply("a\nb"))
        assertEquals(null to "b", MultisigText.splitKexReply("\nb"))
        assertEquals("a" to null, MultisigText.splitKexReply("a\n"))
        assertEquals("a" to null, MultisigText.splitKexReply("a"))
    }
}
