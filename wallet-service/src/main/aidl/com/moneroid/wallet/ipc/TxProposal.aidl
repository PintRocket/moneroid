package com.moneroid.wallet.ipc;

import com.moneroid.wallet.ipc.ProposedTx;

/**
 * createTx's result. On OK, txs holds one or more transactions (wallet2 may split a
 * payment), kept unsent in the wallet process until commitTx or discardTx.
 */
parcelable TxProposal {
    int status;
    ProposedTx[] txs;
    /** For NOT_ENOUGH_MONEY / NOT_ENOUGH_UNLOCKED: what is available and what is needed. */
    long available;
    long needed;
}
