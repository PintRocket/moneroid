package com.moneroid.wallet.ipc;

import com.moneroid.wallet.ipc.TxProposal;

/** loadSignedTx's result (v11). On OK, proposal is kept for commitTxWithPassword, as after createTx. */
parcelable LoadedTx {
    int status;
    String error;
    @nullable TxProposal proposal;
}
