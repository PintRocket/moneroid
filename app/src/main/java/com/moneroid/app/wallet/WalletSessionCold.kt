package com.moneroid.app.wallet

import android.os.ParcelFileDescriptor
import com.moneroid.wallet.ipc.ColdResult
import com.moneroid.wallet.ipc.IWalletService
import com.moneroid.wallet.ipc.LoadedTx
import com.moneroid.wallet.ipc.UnsignedTxSummary
import com.moneroid.wallet.ipc.WalletCodes
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Offline signing. Files in wallet2's formats, through pipes (Binder can't carry more than
// about 1 MB); the app only moves bytes between SAF and the wallet process.

/** Writes all outputs to [sink] (view-only wallet, online phone). */
suspend fun WalletSession.exportOutputs(sink: () -> OutputStream): ColdResult = locked {
    coldExport(sink) { s, fd -> s.exportOutputs(fd) }
}

/** Full wallet (offline phone). Saved after. */
suspend fun WalletSession.importOutputs(open: () -> InputStream): ColdResult = locked {
    coldImport { s -> withPipe(open) { fd -> s.importOutputs(fd) } }
}

suspend fun WalletSession.exportKeyImages(sink: () -> OutputStream): ColdResult = locked {
    coldExport(sink) { s, fd -> s.exportKeyImages(fd) }
}

/** View-only wallet; asks the (trusted) node which key images are spent. Saved after. */
suspend fun WalletSession.importKeyImages(open: () -> InputStream): ColdResult = locked {
    coldImport { s -> withPipe(open) { fd -> s.importKeyImages(fd) } }
}

/** View-only wallet: the proposal from [createTx] as an unsigned transaction file. */
suspend fun WalletSession.exportUnsignedTx(password: CharArray, sink: () -> OutputStream): Int = locked {
    if (open.value == null) return@locked WalletCodes.NO_WALLET.also { password.fill('\u0000') }
    if (passwordWait() > 0) return@locked WalletCodes.WRONG_PASSWORD.also { password.fill('\u0000') }
    val pw = WalletSession.utf8(password)
    val (st, written) = try {
        withContext(Dispatchers.IO) { withSink(sink) { fd -> svc().exportUnsignedTx(pw, fd) } }
    } finally {
        pw.fill(0)
    }
    notePrompt(st)
    if (st == WalletCodes.OK && !written) WalletCodes.IO_ERROR else st
}

/** Full wallet: parses an unsigned transaction file and keeps it for [signUnsignedTx]. */
suspend fun WalletSession.loadUnsignedTx(open: () -> InputStream): UnsignedTxSummary = locked {
    withContext(Dispatchers.IO) { withPipe(open) { fd -> svc().loadUnsignedTx(fd) } }
}

suspend fun WalletSession.signUnsignedTx(password: CharArray, sink: () -> OutputStream): ColdResult = locked {
    val o = open.value ?: return@locked failedCold(WalletCodes.NO_WALLET).also { password.fill('\u0000') }
    if (passwordWait() > 0) return@locked failedCold(WalletCodes.WRONG_PASSWORD).also { password.fill('\u0000') }
    val pw = WalletSession.utf8(password)
    val (r, written) = try {
        withContext(Dispatchers.IO) { withSink(sink) { fd -> svc().signUnsignedTx(pw, fd) } }
    } finally {
        pw.fill(0)
    }
    notePrompt(r.status)
    if (r.status == WalletCodes.OK) {
        // Signing imports the outputs in the file and stores the transaction keys.
        saveLocked(o.entry)
        if (!written) r.status = WalletCodes.IO_ERROR
    }
    r
}

suspend fun WalletSession.discardUnsignedTx(): Unit = locked {
    withContext(Dispatchers.IO) { runCatching { svc().discardUnsignedTx() } }
}

/** Parses a signed transaction file into the proposal [commitTx] relays. */
suspend fun WalletSession.loadSignedTx(open: () -> InputStream): LoadedTx = locked {
    withContext(Dispatchers.IO) { withPipe(open) { fd -> svc().loadSignedTx(fd) } }
}


internal suspend fun WalletSession.coldExport(sink: () -> OutputStream, call: (IWalletService, ParcelFileDescriptor) -> ColdResult): ColdResult {
    if (open.value == null) return failedCold(WalletCodes.NO_WALLET)
    val s = svc()
    val (r, written) = withContext(Dispatchers.IO) { withSink(sink) { fd -> call(s, fd) } }
    if (r.status == WalletCodes.OK && !written) r.status = WalletCodes.IO_ERROR
    return r
}

internal suspend fun WalletSession.coldImport(call: (IWalletService) -> ColdResult): ColdResult {
    val o = open.value ?: return failedCold(WalletCodes.NO_WALLET)
    val s = svc()
    val r = withContext(Dispatchers.IO) { call(s) }
    if (r.status == WalletCodes.OK) {
        accountsChanged(o)
        saveLocked(o.entry)
    }
    return r
}

internal fun failedCold(status: Int) = ColdResult().apply { this.status = status; txids = emptyArray(); error = "" }
