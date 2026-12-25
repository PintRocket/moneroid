package com.moneroid.wallet.ipc;

/**
 * One row of an account's history, as upstream wallet_api builds it
 * (src/wallet/api/transaction_history.cpp), except that an incoming transaction paying
 * several of our subaddresses is one row. Amounts in atomic units.
 */
parcelable WalletTx {
    /** 64 hex digits. */
    String txid;
    boolean incoming;
    /** In the pool (incoming) or not yet mined (outgoing). */
    boolean pending;
    /** Outgoing, rejected by the network. */
    boolean failed;
    boolean coinbase;
    /**
     * wallet2::is_transfer_unlocked; always true for outgoing. A time-based unlock time is
     * checked against the connected node's time, or the phone's clock while offline.
     */
    boolean unlocked;
    /** Outgoing: what the recipients got, without change and fee. */
    long amount;
    /** Outgoing only. */
    long fee;
    /** Block height; 0 while pending. */
    long height;
    /** Unix seconds. */
    long timestamp;
    /** 0 = standard. Otherwise a block height (< 500000000) or a Unix time. */
    long unlockTime;
    int account;
    /** Minor subaddress indices: receiving ones (incoming) or spent from (outgoing). */
    int[] subaddresses;
    /** Hex; empty if none. */
    String paymentId;
    /** wallet2 tx note; may be empty. */
    String note;
    /** Outgoing recipients, known only for transactions this wallet file created. */
    String[] destinationAddresses;
    long[] destinationAmounts;
}
