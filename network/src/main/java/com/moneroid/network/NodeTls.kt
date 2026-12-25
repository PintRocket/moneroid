package com.moneroid.network

import android.annotation.SuppressLint
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * TLS for user-added nodes: encryption only, the certificate is not checked
 * (docs/CONSENT.md "Certificates"). Most nodes use a self-signed certificate
 * that monerod replaces at every start, so neither CA checks nor saved pins work for them.
 * Same as wallet2 / Monero GUI with the default `--daemon-ssl autodetect`.
 *
 * This protects against someone who only listens, not against someone who can intercept
 * the connection. Tor (.onion) nodes are authenticated by their address instead.
 */
internal object NodeTls {
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private val trust = object : X509TrustManager {
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) throw CertificateException("no certificate")
        }

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("not a server")

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    val socketFactory: SSLSocketFactory by lazy {
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory
    }

    /** The certificate isn't checked, so neither is the name in it. */
    @SuppressLint("BadHostnameVerifier")
    val hostnameVerifier = HostnameVerifier { _, _ -> true }
}
