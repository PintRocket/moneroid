package com.moneroid.wallet.ipc;

/**
 * Offline signing results (v11). a/b/c depend on the call:
 * exportOutputs: a = outputs; importOutputs: a = imported; exportKeyImages: a = key images;
 * importKeyImages: a = height of the last spent output, b = spent, c = unspent (atomic units);
 * signUnsignedTx: txids of the signed transactions.
 */
parcelable ColdResult {
    int status;
    long a;
    long b;
    long c;
    String[] txids;
    /** wallet2's own message (English) when status is FILE_REJECTED; otherwise empty. */
    String error;
}
