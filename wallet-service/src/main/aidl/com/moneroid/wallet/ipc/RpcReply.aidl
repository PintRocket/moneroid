package com.moneroid.wallet.ipc;

import com.moneroid.wallet.ipc.RpcHeader;

/**
 * Returned immediately by IRpcTransport.call. Metadata travels in the Binder reply. The
 * body ALWAYS goes through a pipe, never inline: Binder caps a transaction at about
 * 1 MiB, and wallet sync responses are far larger.
 *
 * Gateway (app) side: it writes the body on a background coroutine, never on the Binder
 * thread, so a full pipe buffer can't deadlock the call. It enforces the configurable
 * response cap (default 64 MiB). On any failure, cap overrun or "Go offline", it
 * closes the pipe early. Both pipe ends are closed in finally blocks.
 *
 * Native (isolated) side: it takes the fd with detachFd() and hands it to JNI, so the
 * body never touches the isolated process's Java heap. It reads until EOF, then checks
 * the byte count against contentLength (always known: the gateway refuses replies
 * without Content-Length). A short, long or early-closed body is a failed request,
 * never a valid one.
 */
parcelable RpcReply {
    /** Echo of the request ID; lets the native side match replies, and ties log entries together. */
    long requestId;

    /** >= 100: HTTP status. Negative: gateway error (see RpcCodes), with no body. */
    int status;

    @nullable RpcHeader[] headers;

    /** Content-Length from the node, or -1 if absent (chunked). */
    long contentLength = -1;

    /** Read end of ParcelFileDescriptor.createPipe(); null exactly when status < 0. */
    @nullable ParcelFileDescriptor body;
}
