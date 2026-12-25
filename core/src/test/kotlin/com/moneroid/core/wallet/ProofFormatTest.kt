package com.moneroid.core.wallet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProofFormatTest {
    @Test fun headers() {
        assertEquals(ProofFormat.Kind.PAYMENT, ProofFormat.kind("OutProofV2abc"))
        assertEquals(ProofFormat.Kind.PAYMENT, ProofFormat.kind(" InProofV1abc "))
        assertEquals(ProofFormat.Kind.SPEND, ProofFormat.kind("SpendProofV1xyz"))
        assertEquals(ProofFormat.Kind.RESERVE, ProofFormat.kind("ReserveProofV2xyz"))
    }

    @Test fun txKeys() {
        assertEquals(ProofFormat.Kind.TX_KEY, ProofFormat.kind("a".repeat(64)))
        assertEquals(ProofFormat.Kind.TX_KEY, ProofFormat.kind("0F".repeat(64)))
        assertNull(ProofFormat.kind("a".repeat(63)))
        assertNull(ProofFormat.kind("g".repeat(64)))
        assertNull(ProofFormat.kind(""))
        assertNull(ProofFormat.kind("SigV2abc"))
    }
}
