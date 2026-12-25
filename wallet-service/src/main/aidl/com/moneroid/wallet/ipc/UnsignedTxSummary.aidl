package com.moneroid.wallet.ipc;

/**
 * What an unsigned transaction file does (v11), as simplewallet shows it before signing.
 * Destinations exclude change and are merged per address.
 */
parcelable UnsignedTxSummary {
    int status;
    int txCount;
    long amountIn;
    long fee;
    long change;
    int minRing;
    int dummyOutputs;
    long outputsToImport;
    String[] destinationAddresses;
    long[] destinationAmounts;
    /** Empty if there is no change. */
    String changeAddress;
    /** Hex of the encrypted payment ID; empty if none. */
    String paymentId;
    String error;
}
