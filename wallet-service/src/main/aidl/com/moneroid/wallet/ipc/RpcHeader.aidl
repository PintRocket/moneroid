package com.moneroid.wallet.ipc;

/** One HTTP response header, relayed from the gateway. Untrusted input: validate on receipt. */
parcelable RpcHeader {
    String name;
    String value;
}
