package com.moneroid.app.wallet

import com.moneroid.wallet.ipc.IWalletService
import com.moneroid.wallet.ipc.ProofCheck
import com.moneroid.wallet.ipc.SecretResult
import com.moneroid.wallet.ipc.WalletCodes
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Password-gated secrets (proofs, signing, keys, seed) and the checks that need no password.

internal suspend fun WalletSession.secret(password: CharArray, call: (IWalletService, ByteArray) -> SecretResult): SecretResult = locked {
    if (open.value == null) return@locked failed(WalletCodes.NO_WALLET).also { password.fill('\u0000') }
    if (passwordWait() > 0) return@locked failed(WalletCodes.WRONG_PASSWORD).also { password.fill('\u0000') }
    val pw = WalletSession.utf8(password)
    val r = try {
        withContext(Dispatchers.IO) { call(svc(), pw) }
    } finally {
        pw.fill(0)
    }
    notePrompt(r.status)
    r
}

internal fun failed(status: Int) = SecretResult().apply { this.status = status; error = "" }

suspend fun WalletSession.txKey(password: CharArray, txid: String) = secret(password) { s, pw -> s.txKey(pw, txid) }
suspend fun WalletSession.txProof(password: CharArray, txid: String, address: String, message: String) =
    secret(password) { s, pw -> s.txProof(pw, txid, address, message) }
suspend fun WalletSession.spendProof(password: CharArray, txid: String, message: String) =
    secret(password) { s, pw -> s.spendProof(pw, txid, message) }
suspend fun WalletSession.reserveProof(password: CharArray, all: Boolean, account: Int, amount: Long, message: String) =
    secret(password) { s, pw -> s.reserveProof(pw, all, account, amount, message) }
suspend fun WalletSession.keys(password: CharArray) = secret(password) { s, pw -> s.keys(pw) }
suspend fun WalletSession.seed(password: CharArray, passphrase: CharArray): SecretResult {
    val pp = WalletSession.utf8(passphrase)
    return try { secret(password) { s, pw -> s.seedChecked(pw, pp) } } finally { pp.fill(0) }
}

/** Signs what [open] yields (a message's bytes or a picked file), at most 16 MiB. */
suspend fun WalletSession.signData(password: CharArray, viewKey: Boolean, open: () -> InputStream): SecretResult =
    secret(password) { s, pw -> withPipe(open) { fd -> s.signData(pw, fd, viewKey) } }

internal suspend fun WalletSession.check(call: (IWalletService) -> ProofCheck): ProofCheck = locked {
    if (open.value == null) ProofCheck().apply { status = WalletCodes.NO_WALLET; error = "" }
    else withContext(Dispatchers.IO) { call(svc()) }
}

suspend fun WalletSession.checkTxKey(txid: String, key: String, address: String) = check { it.checkTxKey(txid, key, address) }
suspend fun WalletSession.checkTxProof(txid: String, address: String, message: String, signature: String) =
    check { it.checkTxProof(txid, address, message, signature) }
suspend fun WalletSession.checkSpendProof(txid: String, message: String, signature: String) =
    check { it.checkSpendProof(txid, message, signature) }
suspend fun WalletSession.checkReserveProof(address: String, message: String, signature: String) =
    check { it.checkReserveProof(address, message, signature) }
suspend fun WalletSession.verifyData(address: String, signature: String, open: () -> InputStream) =
    check { s -> withPipe(open) { fd -> s.verifyData(fd, address, signature) } }
