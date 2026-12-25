package com.moneroid.wallet.ipc;

/** Result of checking a proof or verifying a signature (v10). Fields not used by a check stay 0/false. */
parcelable ProofCheck {
    int status;
    /** The proof or signature is valid. */
    boolean good;
    /** Payment proof / tx key: atomic units the address received in the transaction. */
    long received;
    boolean inPool;
    long confirmations;
    /** Reserve proof: total proven, and how much of it is already spent. */
    long total;
    long spent;
    /** Signature: 1 spend key, 2 view key, 0 unknown. */
    int signatureType;
    /** Signature made by an older wallet version (v1 format). */
    boolean oldSignature;
    String error;
}
