package com.moneroid.wallet.ipc;

/** One transaction of a send proposal, as wallet2 built it. Amounts in atomic units. */
parcelable ProposedTx {
    /** 64 hex digits. */
    String txid;
    long fee;
    /** Transaction weight in bytes: what the fee is charged on. */
    long weight;
    /** To recipients, without change and fee. */
    long amount;
    /** Rebuilt from the keys being paid, not echoed from the request. */
    String[] destinationAddresses;
    long[] destinationAmounts;
}
