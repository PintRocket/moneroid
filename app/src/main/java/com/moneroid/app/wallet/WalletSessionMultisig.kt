package com.moneroid.app.wallet

import com.moneroid.wallet.ipc.ColdResult
import com.moneroid.wallet.ipc.LoadedTx
import com.moneroid.wallet.ipc.MultisigStatus
import com.moneroid.wallet.ipc.MultisigTxSummary
import com.moneroid.wallet.ipc.SecretResult
import com.moneroid.wallet.ipc.WalletCodes
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Multisig on an open wallet. Opt-in per wallet (upstream's experimental switch).

suspend fun WalletSession.multisigStatus(): MultisigStatus? = locked {
    if (open.value == null) null else withContext(Dispatchers.IO) { svc().multisigStatus() }
}

/** Settings › Wallet's switch. Saved after. */
suspend fun WalletSession.setMultisigEnabled(password: CharArray, enabled: Boolean): Int = locked {
    val o = open.value ?: return@locked WalletCodes.NO_WALLET.also { password.fill('\u0000') }
    if (passwordWait() > 0) return@locked WalletCodes.WRONG_PASSWORD.also { password.fill('\u0000') }
    val pw = WalletSession.utf8(password)
    val st = try {
        withContext(Dispatchers.IO) { svc().setMultisigEnabled(pw, enabled) }
    } finally {
        pw.fill(0)
    }
    notePrompt(st)
    if (st == WalletCodes.OK) saveLocked(o.entry) else st
}

suspend fun WalletSession.multisigKexMessage(password: CharArray) = secret(password) { s, pw -> s.multisigKexMessage(pw) }

/** One key-exchange round; [threshold] only in the first (0 later). Saved after: the keys change. */
suspend fun WalletSession.multisigRound(password: CharArray, threshold: Int, messages: List<String>): SecretResult = locked {
    val o = open.value ?: return@locked failed(WalletCodes.NO_WALLET).also { password.fill('\u0000') }
    if (passwordWait() > 0) return@locked failed(WalletCodes.WRONG_PASSWORD).also { password.fill('\u0000') }
    val pw = WalletSession.utf8(password)
    val list = MultisigText.encode(messages)
    val r = try {
        withContext(Dispatchers.IO) { svc().multisigRound(pw, threshold, list) }
    } finally {
        pw.fill(0)
        list.fill(0)
    }
    notePrompt(r.status)
    if (r.status == WalletCodes.OK) {
        val st = saveLocked(o.entry)
        if (st != WalletCodes.OK) r.status = st
        accountsChanged(o)
    }
    r
}

/** Sync info for the others. Saved after (wallet2 records new nonces). */
suspend fun WalletSession.exportMultisigInfo(sink: () -> OutputStream): ColdResult = locked {
    val r = coldExport(sink) { s, fd -> s.exportMultisigInfo(fd) }
    open.value?.let { saveLocked(it.entry) }
    r
}

/** The others' sync info, one file each; all read here, at most 16 MiB together. Saved after. */
suspend fun WalletSession.importMultisigInfo(opens: List<() -> InputStream>): ColdResult = locked {
    val read = try {
        withContext(Dispatchers.IO) { opens.map { open -> open().use { WalletSession.readUpTo(it, WalletCodes.MAX_COLD_FILE_BYTES) } } }
    } catch (_: java.io.IOException) {
        return@locked failedCold(WalletCodes.IO_ERROR)
    }
    val files = read.filterNotNull()
    if (files.size != read.size) return@locked failedCold(WalletCodes.TOO_LARGE)
    val list = MultisigText.list(files)
    if (list.size > WalletCodes.MAX_COLD_FILE_BYTES) return@locked failedCold(WalletCodes.TOO_LARGE)
    coldImport { s -> withPipe({ list.inputStream() }) { fd -> s.importMultisigInfo(fd) } }
}

suspend fun WalletSession.loadMultisigTx(open: () -> InputStream): MultisigTxSummary = locked {
    withContext(Dispatchers.IO) { withPipe(open) { fd -> svc().loadMultisigTx(fd) } }
}

/** Adds this member's signature. Saved after (wallet2 marks the nonces used). */
suspend fun WalletSession.signMultisigTx(password: CharArray, sink: () -> OutputStream): ColdResult = locked {
    val o = open.value ?: return@locked failedCold(WalletCodes.NO_WALLET).also { password.fill('\u0000') }
    if (passwordWait() > 0) return@locked failedCold(WalletCodes.WRONG_PASSWORD).also { password.fill('\u0000') }
    val pw = WalletSession.utf8(password)
    val (r, written) = try {
        withContext(Dispatchers.IO) { withSink(sink) { fd -> svc().signMultisigTx(pw, fd) } }
    } finally {
        pw.fill(0)
    }
    notePrompt(r.status)
    if (r.status == WalletCodes.OK) {
        saveLocked(o.entry)
        if (!written) r.status = WalletCodes.IO_ERROR
    }
    r
}

suspend fun WalletSession.multisigTxToProposal(): LoadedTx = locked {
    withContext(Dispatchers.IO) { svc().multisigTxToProposal() }
}

/** Forgets the kept last setup message (ready wallets). Saved after. */
suspend fun WalletSession.clearMultisigKexMessage(): Int = locked {
    val o = open.value ?: return@locked WalletCodes.NO_WALLET
    val st = withContext(Dispatchers.IO) { svc().clearMultisigKexMessage() }
    if (st == WalletCodes.OK) saveLocked(o.entry) else st
}

suspend fun WalletSession.discardMultisigTx(): Unit = locked {
    withContext(Dispatchers.IO) { runCatching { svc().discardMultisigTx() } }
}
