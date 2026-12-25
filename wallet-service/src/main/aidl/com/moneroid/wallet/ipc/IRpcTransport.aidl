package com.moneroid.wallet.ipc;

import com.moneroid.wallet.ipc.RpcReply;

/**
 * Isolated wallet process -> app. Implemented in :app, which validates the arguments and
 * forwards them to the NetworkGateway (consent, Tor, TLS, kill switch all apply there).
 * Only the isolated process holds a reference to the implementing binder.
 *
 * Everything arriving here is untrusted. The app rejects (RpcCodes.INVALID) any request
 * body over 256 KiB, any method other than GET/POST, and any malformed path. It never
 * truncates.
 */
interface IRpcTransport {
    /**
     * Returns as soon as the gateway has status and headers. The body follows through
     * RpcReply.body. requestId is chosen by the caller and echoed in the reply.
     */
    RpcReply call(long requestId, String method, String path, String contentType, in byte[] body);
}
