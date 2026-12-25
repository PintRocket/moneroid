package com.moneroid.app.wallet

import com.moneroid.wallet.ipc.WalletCodes
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Export and import of wallet files (Settings › Wallet › Export, wallet list › Import).

/** [entry]: the wallet whose files may now be exported; null unless [status] is OK. */
data class ExportResult(val status: Int, val entry: WalletEntry? = null)

/**
 * Password first, then the files: the open wallet is saved. [exportKeys] and [exportCache] then
 * copy its two wallet2 files, unwrapped from the Keystore layer only, so they are protected by
 * the wallet's own password, as a desktop wallet's are (docs/ARCHITECTURE.md "Files and wallet storage").
 */
suspend fun WalletSession.prepareExport(password: CharArray): ExportResult = locked {
    val o = open.value ?: return@locked ExportResult(WalletCodes.NO_WALLET).also { password.fill('\u0000') }
    if (passwordWait() > 0) return@locked ExportResult(WalletCodes.WRONG_PASSWORD).also { password.fill('\u0000') }
    val pw = WalletSession.utf8(password)
    val r = try { withContext(Dispatchers.IO) { svc().keys(pw) } } finally { pw.fill(0) }
    r.text?.fill(0)
    notePrompt(r.status)
    if (r.status != WalletCodes.OK) return@locked ExportResult(r.status)
    val st = saveLocked(o.entry)
    if (st != WalletCodes.OK) return@locked ExportResult(st)
    ExportResult(WalletCodes.OK, o.entry)
}

/** Writes the stored .keys file to [out]. Throws IOException if that fails. */
suspend fun WalletSession.exportKeys(entry: WalletEntry, out: OutputStream) {
    files.readWallet(entry.id) { keys, _ -> out.write(keys) } ?: throw IOException("no wallet")
}

/** As [exportKeys], for the cache file. */
suspend fun WalletSession.exportCache(entry: WalletEntry, out: OutputStream) {
    files.readWallet(entry.id) { _, cache -> cache.copyTo(out) } ?: throw IOException("no wallet")
}

/**
 * Open (import) a wallet2 .keys file, with its cache file if the user has it. wallet2 in
 * the wallet process parses it (untrusted input stays in the sandbox); only after a
 * successful load is it saved under the Keystore layer as a new wallet entry.
 */
suspend fun WalletSession.importFiles(name: String, keys: () -> InputStream, cache: (() -> InputStream)?, password: CharArray): Int = locked {
    if (open.value != null) return@locked WalletCodes.ALREADY_OPEN.also { password.fill('\u0000') }
    val pw = WalletSession.utf8(password)
    val st = try {
        val k = withContext(Dispatchers.IO) { keys().use { WalletSession.readUpTo(it, WalletStore.MAX_KEYS) } }
            ?: return@locked WalletCodes.TOO_LARGE
        // The wallet process refuses a cache over its cap.
        if (cache == null) openWithPipes(pw, k, null)
        else withContext(Dispatchers.IO) { cache().use { openWithPipes(pw, k, it) } }
    } catch (_: IOException) {
        WalletCodes.IO_ERROR
    } catch (_: SecurityException) {
        WalletCodes.IO_ERROR
    } finally {
        pw.fill(0)
    }
    if (st != WalletCodes.OK) return@locked st
    addAndSave(name)
}
