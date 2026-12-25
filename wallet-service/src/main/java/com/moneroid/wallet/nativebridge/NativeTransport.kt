package com.moneroid.wallet.nativebridge

import android.os.RemoteException
import com.moneroid.wallet.ipc.IRpcTransport
import com.moneroid.wallet.ipc.RpcCodes
import java.util.concurrent.atomic.AtomicLong

/**
 * Called from native code (GatewayHttpClient via jni_gateway_transport.cpp) on the wallet
 * thread. Forwards one request to the app over IRpcTransport and gives the response pipe
 * to native code as a raw fd, so the body never enters this process's Java heap.
 *
 * Names and signatures are looked up from JNI: keep in sync with jni_gateway_transport.cpp
 * and the R8 keep rule in consumer-rules.pro.
 */
internal class NativeTransport(private val transport: IRpcTransport) {
    private val nextId = AtomicLong(1)

    /**
     * Returns [status, httpCode, contentLength, fd]. status: 0 = HTTP exchange happened,
     * otherwise an RpcCodes error and fd = -1. The caller owns fd and must close it.
     */
    fun call(method: ByteArray, path: ByteArray, contentType: ByteArray, body: ByteArray): LongArray {
        val id = nextId.getAndIncrement()
        val reply = try {
            transport.call(
                id,
                String(method, Charsets.US_ASCII),
                String(path, Charsets.US_ASCII),
                String(contentType, Charsets.US_ASCII),
                body,
            )
        } catch (e: RemoteException) {
            return failure(RpcCodes.FAILED)
        } catch (e: RuntimeException) { // e.g. SecurityException from a confused binder
            return failure(RpcCodes.FAILED)
        }
        val pfd = reply.body
        // Reply must match the request and be coherent; anything else is a failure, and
        // a stray fd is closed here.
        if (reply.requestId != id || reply.status < 0 || reply.status !in 100..599 ||
            pfd == null || reply.contentLength < 0
        ) {
            pfd?.close()
            return failure(if (reply.status < 0) reply.status else RpcCodes.FAILED)
        }
        return longArrayOf(0, reply.status.toLong(), reply.contentLength, pfd.detachFd().toLong())
    }

    private fun failure(code: Int) = longArrayOf(code.toLong(), 0, -1, -1)
}
