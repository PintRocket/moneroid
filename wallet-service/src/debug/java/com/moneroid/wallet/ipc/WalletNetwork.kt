package com.moneroid.wallet.ipc

import com.moneroid.core.wallet.MoneroNetwork

/** The one network this build works on, for every module. Dev builds handle test coins only. */
public val WALLET_NETWORK: MoneroNetwork = MoneroNetwork.STAGENET
