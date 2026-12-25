package com.moneroid.core.wallet

/** The Monero networks. [id] is upstream's cryptonote::network_type, [rpcPort] monerod's default RPC port. */
public enum class MoneroNetwork(public val id: Int, public val rpcPort: Int) {
    MAINNET(0, 18081),
    TESTNET(1, 28081),
    STAGENET(2, 38081),
}
