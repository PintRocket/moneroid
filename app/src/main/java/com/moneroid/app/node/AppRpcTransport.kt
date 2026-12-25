package com.moneroid.app.node

import android.os.ParcelFileDescriptor
import com.moneroid.core.net.NetworkGateway
import com.moneroid.core.net.Purpose
import com.moneroid.core.net.RpcRequest
import com.moneroid.core.net.RpcResult
import com.moneroid.wallet.ipc.IRpcTransport
import com.moneroid.wallet.ipc.RpcCodes
import com.moneroid.wallet.ipc.RpcReply
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Called from the isolated process on a Binder thread. Every argument is untrusted:
 * validate, then hand to the [NetworkGateway], which sends it to the node the user
 * tapped and nowhere else. Only the isolated process holds this binder (it is passed to
 * it and nowhere else), so possession is the capability.
 *
 * The body goes back through a pipe, written on a background thread so a full pipe can't
 * block the Binder call. The native side checks the byte count against contentLength, so
 * a body cut short (Go offline, broken connection) is a failed request, never a valid one.
 */
internal class AppRpcTransport(private val gateway: NetworkGateway) : IRpcTransport.Stub() {
    private val pumps = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun call(requestId: Long, method: String?, path: String?, contentType: String?, body: ByteArray?): RpcReply {
        if (method == null || path == null || contentType == null || body == null || body.size > RpcCodes.MAX_REQUEST_BODY) {
            return error(requestId, RpcCodes.INVALID)
        }
        val request = try {
            RpcRequest(method, path, contentType, body)
        } catch (_: IllegalArgumentException) {
            return error(requestId, RpcCodes.INVALID)
        }
        // A Binder thread may block: the wallet thread on the other side waits anyway.
        val result = try {
            runBlocking { gateway.rpc(request, Purpose.NODE_RPC) }
        } finally {
            body.fill(0) // may hold wallet data (key images, outputs asked for)
        }
        return when (result) {
            RpcResult.Offline -> error(requestId, RpcCodes.OFFLINE)
            is RpcResult.Failed -> error(requestId, RpcCodes.FAILED)
            is RpcResult.Ok -> reply(requestId, result)
        }
    }

    private fun reply(requestId: Long, ok: RpcResult.Ok): RpcReply {
        val (read, write) = try {
            ParcelFileDescriptor.createPipe()
        } catch (_: IOException) {
            ok.body.close()
            return error(requestId, RpcCodes.FAILED)
        }
        pumps.launch { pump(ok.body, write) }
        return RpcReply().apply {
            this.requestId = requestId
            status = ok.status
            headers = null
            contentLength = ok.contentLength
            // Written as a return value, so the Parcel closes our copy of the fd.
            this.body = read
        }
    }

    private fun pump(input: InputStream, write: ParcelFileDescriptor) {
        try {
            input.use { i -> ParcelFileDescriptor.AutoCloseOutputStream(write).use { o -> i.copyTo(o, 64 * 1024) } }
        } catch (_: IOException) {
            // Closed early: the reader sees fewer bytes than contentLength and fails the request.
        } finally {
            runCatching { write.close() }
        }
    }

    private fun error(requestId: Long, status: Int) = RpcReply().apply {
        this.requestId = requestId
        this.status = status
        this.headers = null
        this.body = null // errors carry no body
    }
}
