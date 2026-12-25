package com.moneroid.wallet.ipc;

/** Multisig state of the open wallet (v13). */
parcelable MultisigStatus {
    int status;
    /** wallet2's enable-multisig-experimental flag, kept in the keys file. */
    boolean enabled;
    boolean multisig;
    /** Key exchange finished. */
    boolean ready;
    /** A full wallet with no history can start a key exchange. */
    boolean canSetup;
    /** Sync info must be exchanged before spending. */
    boolean partialKeyImages;
    /** Ready, and the last setup message is still kept for slower members. */
    boolean setupMessageKept;
    int threshold;
    int total;
    int roundsPassed;
    int roundsRequired;
}
