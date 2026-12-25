package com.moneroid.wallet.ipc;

import com.moneroid.wallet.ipc.UnsignedTxSummary;

/** A multisig transaction set to co-sign or submit (v13). */
parcelable MultisigTxSummary {
    int status;
    int signers;
    int threshold;
    boolean signedByMe;
    UnsignedTxSummary summary;
}
