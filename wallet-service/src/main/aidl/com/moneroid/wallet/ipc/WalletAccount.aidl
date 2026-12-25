package com.moneroid.wallet.ipc;

/** One account of the open wallet. Amounts in atomic units (wallet2 uint64, as long). */
parcelable WalletAccount {
    int index;
    /** wallet2 label of subaddress {index, 0}; may be empty. */
    String label;
    /** Address of subaddress {index, 0} (the primary address for index 0). */
    String address;
    long balance;
    long unlocked;
}
