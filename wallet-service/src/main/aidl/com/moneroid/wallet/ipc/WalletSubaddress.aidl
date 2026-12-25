package com.moneroid.wallet.ipc;

/** One subaddress of an account (Receive › Addresses). */
parcelable WalletSubaddress {
    int index;
    /** wallet2 label; may be empty. */
    String label;
    String address;
    /** Has received an output, confirmed or in the pool. */
    boolean used;
}
