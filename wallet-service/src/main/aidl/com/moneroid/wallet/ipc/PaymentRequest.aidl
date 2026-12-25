package com.moneroid.wallet.ipc;

/** A parsed monero: URI (wallet2::parse_uri). Empty strings and 0 when absent. */
parcelable PaymentRequest {
    String address;
    String paymentId;
    long amount;
    String description;
    String recipientName;
}
