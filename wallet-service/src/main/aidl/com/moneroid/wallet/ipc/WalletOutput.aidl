package com.moneroid.wallet.ipc;

/** One unspent output of an account (Send › Advanced › Outputs). */
parcelable WalletOutput {
    /** Output public key, 64 hex: what createTxFrom's inputs name. */
    String publicKey;
    String txid;
    long amount;
    long height;
    /** Receiving subaddress (minor index). */
    int subaddress;
    boolean unlocked;
    /** Frozen in the wallet file (CLI freeze): never spent, not selectable. */
    boolean frozen;
}
