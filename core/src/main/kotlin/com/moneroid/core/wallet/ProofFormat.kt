package com.moneroid.core.wallet

/**
 * Which check a pasted proof needs, from its header (wallet2.cpp: get_tx_proof writes
 * "OutProofV2"/"InProofV2", get_spend_proof "SpendProofV1", get_reserve_proof
 * "ReserveProofV2"; a transaction key is plain hex). wallet2 checks the header again,
 * so a wrong guess only ends in its own error.
 */
public object ProofFormat {
    public enum class Kind { PAYMENT, SPEND, RESERVE, TX_KEY }

    public fun kind(proof: String): Kind? {
        val p = proof.trim()
        return when {
            p.startsWith("OutProofV") || p.startsWith("InProofV") -> Kind.PAYMENT
            p.startsWith("SpendProofV") -> Kind.SPEND
            p.startsWith("ReserveProofV") -> Kind.RESERVE
            // One 32-byte key, or more with additional per-output keys.
            p.length >= 64 && p.length % 64 == 0 && p.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } -> Kind.TX_KEY
            else -> null
        }
    }
}
