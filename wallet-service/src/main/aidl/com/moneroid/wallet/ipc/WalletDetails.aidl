package com.moneroid.wallet.ipc;

/** Settings › Wallet › Info (v10). */
parcelable WalletDetails {
    boolean watchOnly;
    /** Has a seed (false for wallets made from keys). */
    boolean deterministic;
    long restoreHeight;
    String primaryAddress;
    /** v12: view-only wallet with outputs whose key images aren't imported yet. */
    boolean missingKeyImages;
}
