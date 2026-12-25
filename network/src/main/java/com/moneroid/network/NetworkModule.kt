package com.moneroid.network

import com.moneroid.core.net.NetworkGateway

/** The sole public entry point of :network. Called once, from the app's composition root. */
public object NetworkModule {
    public fun createGateway(): NetworkGateway = NodeGateway(HttpTransport())
}
