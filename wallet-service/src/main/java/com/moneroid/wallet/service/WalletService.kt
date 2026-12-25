package com.moneroid.wallet.service

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import com.moneroid.wallet.ipc.ColdResult
import com.moneroid.wallet.ipc.IRpcTransport
import com.moneroid.wallet.ipc.IWalletService
import com.moneroid.wallet.ipc.LoadedTx
import com.moneroid.wallet.ipc.MultisigStatus
import com.moneroid.wallet.ipc.MultisigTxSummary
import com.moneroid.wallet.ipc.PaymentRequest
import com.moneroid.wallet.ipc.ProofCheck
import com.moneroid.wallet.ipc.SecretResult
import com.moneroid.wallet.ipc.TxProposal
import com.moneroid.wallet.ipc.UnsignedTxSummary
import com.moneroid.wallet.ipc.WALLET_NETWORK
import com.moneroid.wallet.ipc.WalletAccount
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletContact
import com.moneroid.wallet.ipc.WalletDetails
import com.moneroid.wallet.ipc.WalletOutput
import com.moneroid.wallet.ipc.WalletSubaddress
import com.moneroid.wallet.ipc.WalletTx
import com.moneroid.wallet.nativebridge.NativeBridge
import com.moneroid.wallet.nativebridge.NativeTransport
import java.util.concurrent.atomic.AtomicReference

/**
 * Runs in the isolated ":wallet" process and hosts the JNI bridge to wallet2.
 * It holds no keys at rest and has no file access: wallet data is passed in from the app
 * and, when encrypted at rest, decrypted only by the app.
 */
class WalletService : Service() {

    private val transport = AtomicReference<IRpcTransport?>(null)

    private val binder = object : IWalletService.Stub() {
        // Check the caller for every transaction, including ones added later, before
        // any argument is unmarshalled.
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (Binder.getCallingUid() != applicationInfo.uid) {
                throw SecurityException("caller is not this app")
            }
            return super.onTransact(code, data, reply, flags)
        }

        override fun protocolVersion(): Int = IWalletService.PROTOCOL_VERSION

        override fun attachTransport(t: IRpcTransport?) {
            requireNotNull(t) { "transport" }
            check(transport.compareAndSet(null, t)) { "transport already attached" }
            check(NativeBridge.nativeAttachTransport(NativeTransport(t))) { "native transport" }
        }

        override fun isolationProbe(appFilesDir: String?): Int {
            require(appFilesDir == null || appFilesDir.length in 1..MAX_PATH_CHARS) { "path" }
            return NativeBridge.probeIsolation(appFilesDir)
        }

        // ---- v2 wallet methods. Every argument is checked again in native code.

        override fun createWallet(password: ByteArray?, seedLanguage: String?): Int {
            if (password == null || seedLanguage == null) return WalletCodes.INVALID_INPUT
            return NativeBridge.nativeCreateWallet(password, WALLET_NETWORK.id, seedLanguage.toByteArray(Charsets.UTF_8))
                .also { password.fill(0) }
        }

        override fun restoreWallet(password: ByteArray?, seed: ByteArray?, restoreHeight: Long): Int =
            restoreWalletWithPassphrase(password, seed, ByteArray(0), restoreHeight)

        override fun restoreWalletWithPassphrase(password: ByteArray?, seed: ByteArray?, passphrase: ByteArray?, restoreHeight: Long): Int {
            if (password == null || seed == null || passphrase == null || restoreHeight < 0) return WalletCodes.INVALID_INPUT
            return NativeBridge.nativeRestoreWallet(password, WALLET_NETWORK.id, seed, passphrase, restoreHeight)
                .also { password.fill(0); seed.fill(0); passphrase.fill(0) }
        }

        override fun openWallet(password: ByteArray?, keys: ParcelFileDescriptor?, cache: ParcelFileDescriptor?): Int {
            // Take ownership of the fds first, so they're closed on every path.
            val keysFd = keys?.detachFd() ?: -1
            val cacheFd = cache?.detachFd() ?: -1
            if (password == null || keysFd < 0) {
                closeFd(keysFd)
                closeFd(cacheFd)
                return WalletCodes.INVALID_INPUT
            }
            return NativeBridge.nativeOpenWallet(password, WALLET_NETWORK.id, keysFd, cacheFd)
                .also { password.fill(0) }
        }

        override fun saveWallet(files: ParcelFileDescriptor?): Int =
            if (files == null) WalletCodes.INVALID_INPUT else NativeBridge.nativeSaveWallet(files.detachFd())

        override fun seed(password: ByteArray?): ByteArray? = seedWithPassphrase(password, ByteArray(0))

        override fun seedWithPassphrase(password: ByteArray?, passphrase: ByteArray?): ByteArray? {
            if (password == null || passphrase == null) return null
            val status = IntArray(1)
            return NativeBridge.nativeSeed(password, passphrase, status).also { password.fill(0); passphrase.fill(0) }
                .takeIf { status[0] == WalletCodes.OK }
        }

        override fun accounts(): Array<WalletAccount>? =
            NativeBridge.nativeAccounts()?.let(AccountCodec::decode)

        override fun addAccount(label: String?): Int {
            val l = label?.toByteArray(Charsets.UTF_8) ?: return WalletCodes.INVALID_INPUT
            if (l.size > WalletCodes.MAX_LABEL_BYTES) return WalletCodes.INVALID_INPUT
            return NativeBridge.nativeAddAccount(l)
        }

        override fun setAccountLabel(index: Int, label: String?): Int {
            val l = label?.toByteArray(Charsets.UTF_8) ?: return WalletCodes.INVALID_INPUT
            if (index < 0 || l.size > WalletCodes.MAX_LABEL_BYTES) return WalletCodes.INVALID_INPUT
            return NativeBridge.nativeSetAccountLabel(index, l)
        }

        override fun closeWallet() = NativeBridge.nativeCloseWallet()

        override fun refresh(maxBlocks: Int): LongArray {
            if (maxBlocks !in 1..MAX_REFRESH_BLOCKS) return longArrayOf(WalletCodes.INVALID_INPUT.toLong(), 0, 0, 0)
            return NativeBridge.nativeRefresh(maxBlocks) ?: longArrayOf(WalletCodes.INTERNAL.toLong(), 0, 0, 0)
        }

        override fun stopRefresh() = NativeBridge.nativeStopRefresh()

        override fun setTrustedDaemon(trusted: Boolean) = NativeBridge.nativeSetTrustedDaemon(trusted)

        // ---- v6: receive

        override fun subaddresses(account: Int): Array<WalletSubaddress>? =
            if (account < 0) null else NativeBridge.nativeSubaddresses(account)?.let(SubaddressCodec::decode)

        override fun addSubaddress(account: Int, label: String?): Int {
            val l = label.labelBytes() ?: return WalletCodes.INVALID_INPUT
            return if (account < 0) WalletCodes.INVALID_INPUT else NativeBridge.nativeAddSubaddress(account, l)
        }

        override fun setSubaddressLabel(account: Int, index: Int, label: String?): Int {
            val l = label.labelBytes() ?: return WalletCodes.INVALID_INPUT
            return if (account < 0 || index < 0) WalletCodes.INVALID_INPUT else NativeBridge.nativeSetSubaddressLabel(account, index, l)
        }

        override fun paymentUri(account: Int, index: Int, amount: Long, description: String?, recipientName: String?): String? {
            val d = description.labelBytes() ?: return null
            val n = recipientName.labelBytes() ?: return null
            if (account < 0 || index < 0 || amount < 0) return null
            val status = IntArray(1)
            val uri = NativeBridge.nativePaymentUri(account, index, amount, d, n, status) ?: return null
            return if (status[0] == WalletCodes.OK) String(uri, Charsets.UTF_8) else null
        }

        override fun walletHeight(): Long = NativeBridge.nativeWalletHeight()

        override fun history(account: Int, start: Int, count: Int): Array<WalletTx>? {
            if (account < 0 || start < 0 || count !in 1..MAX_PAGE_ROWS) return null
            val rows = NativeBridge.nativeHistory(account)?.let(HistoryCodec::decode) ?: return null
            val all = History.mergeAndSort(rows)
            return all.drop(start).take(count).toTypedArray()
        }

        // ---- v7: send

        override fun maxRecipients(): Int = NativeBridge.nativeMaxRecipients()

        override fun addressInfo(address: String?): Int {
            val a = address?.takeIf { it.length in 1..WalletCodes.MAX_ADDRESS_CHARS } ?: return 0
            return NativeBridge.nativeAddressInfo(a.toByteArray(Charsets.UTF_8))
        }

        override fun parseUri(uri: String?): PaymentRequest? {
            val u = uri?.takeIf { it.length in 1..WalletCodes.MAX_URI_CHARS && '\u0000' !in it } ?: return null
            return NativeBridge.nativeParseUri(u.toByteArray(Charsets.UTF_8))?.let(UriCodec::decode)
        }

        override fun createTx(account: Int, addresses: Array<String>?, amounts: LongArray?, sweepAll: Boolean, priority: Int): TxProposal =
            createTxFrom(account, addresses, amounts, sweepAll, priority, emptyArray())

        override fun createTxFrom(
            account: Int, addresses: Array<String>?, amounts: LongArray?, sweepAll: Boolean, priority: Int, inputs: Array<String>?,
        ): TxProposal {
            val fail = TxProposal().apply { status = WalletCodes.INVALID_INPUT; txs = emptyArray() }
            if (account < 0 || addresses == null || amounts == null || inputs == null) return fail
            if (priority !in WalletCodes.PRIORITY_AUTO..WalletCodes.PRIORITY_MAX) return fail
            val req = ProposalCodec.request(addresses, amounts, sweepAll, NativeBridge.nativeMaxRecipients(), inputs) ?: return fail
            val reply = NativeBridge.nativeCreateTx(account, req, sweepAll, priority) ?: return fail
            return ProposalCodec.decode(reply) ?: run {
                NativeBridge.nativeDiscardTx() // never leave a proposal the app can't see
                fail.apply { status = WalletCodes.INTERNAL }
            }
        }

        override fun outputs(account: Int, start: Int, count: Int): Array<WalletOutput>? {
            if (account < 0 || start < 0 || count !in 1..MAX_PAGE_ROWS) return null
            val all = NativeBridge.nativeOutputs(account)?.let(OutputCodec::decode) ?: return null
            return all.sortedByDescending { it.height }.drop(start).take(count).toTypedArray()
        }

        override fun commitTx(description: String?): IntArray = intArrayOf(WalletCodes.INVALID_INPUT, 0)

        override fun commitTxWithPassword(password: ByteArray?, description: String?): IntArray {
            try {
                if (password == null) return intArrayOf(WalletCodes.INVALID_INPUT, 0)
                val d = description?.toByteArray(Charsets.UTF_8)
                    ?.takeIf { it.size <= WalletCodes.MAX_NOTE_BYTES && 0.toByte() !in it }
                    ?: return intArrayOf(WalletCodes.INVALID_INPUT, 0)
                val out = IntArray(1)
                val st = NativeBridge.nativeCommitTx(password, d, out)
                return intArrayOf(st, out[0])
            } finally {
                password?.fill(0)
            }
        }

        override fun discardTx() = NativeBridge.nativeDiscardTx()

        override fun contacts(): Array<WalletContact>? = NativeBridge.nativeContacts()?.let(ContactCodec::decode)

        override fun addContact(address: String?, name: String?): Int {
            val a = address.addressBytes() ?: return WalletCodes.INVALID_INPUT
            val n = name.labelBytes() ?: return WalletCodes.INVALID_INPUT
            return NativeBridge.nativeAddContact(a, n)
        }

        override fun setContact(index: Int, expectedAddress: String?, address: String?, name: String?): Int {
            val e = expectedAddress.addressBytes() ?: return WalletCodes.INVALID_INPUT
            val a = address.addressBytes() ?: return WalletCodes.INVALID_INPUT
            val n = name.labelBytes() ?: return WalletCodes.INVALID_INPUT
            return if (index < 0) WalletCodes.INVALID_INPUT else NativeBridge.nativeSetContact(index, e, a, n)
        }

        // ---- v10: proofs, signing, keys

        override fun txKey(password: ByteArray?, txid: String?): SecretResult = withPassword(password) { pw ->
            val t = txid.txidBytes() ?: return@withPassword null
            NativeBridge.nativeTxKey(pw, t)
        }

        override fun txProof(password: ByteArray?, txid: String?, address: String?, message: String?): SecretResult =
            withPassword(password) { pw ->
                val t = txid.txidBytes() ?: return@withPassword null
                val a = address.addressBytes() ?: return@withPassword null
                val m = message.messageBytes() ?: return@withPassword null
                NativeBridge.nativeTxProof(pw, t, a, m)
            }

        override fun spendProof(password: ByteArray?, txid: String?, message: String?): SecretResult = withPassword(password) { pw ->
            val t = txid.txidBytes() ?: return@withPassword null
            val m = message.messageBytes() ?: return@withPassword null
            NativeBridge.nativeSpendProof(pw, t, m)
        }

        override fun reserveProof(password: ByteArray?, all: Boolean, account: Int, amount: Long, message: String?): SecretResult =
            withPassword(password) { pw ->
                val m = message.messageBytes() ?: return@withPassword null
                if (account < 0 || amount < 0 || (!all && amount == 0L)) return@withPassword null
                NativeBridge.nativeReserveProof(pw, all, account, amount, m)
            }

        override fun signData(password: ByteArray?, data: ParcelFileDescriptor?, viewKey: Boolean): SecretResult {
            val fd = data?.detachFd() ?: -1
            if (fd < 0) {
                password?.fill(0)
                return ProofCodec.failedSecret(WalletCodes.INVALID_INPUT)
            }
            return withPassword(password, onInvalid = { closeFd(fd) }) { pw -> NativeBridge.nativeSignData(pw, fd, viewKey) }
        }

        override fun keys(password: ByteArray?): SecretResult = withPassword(password) { pw -> NativeBridge.nativeKeys(pw) }

        override fun seedChecked(password: ByteArray?, passphrase: ByteArray?): SecretResult {
            if (passphrase == null) {
                password?.fill(0)
                return ProofCodec.failedSecret(WalletCodes.INVALID_INPUT)
            }
            return try {
                withPassword(password) { pw -> NativeBridge.nativeSeedChecked(pw, passphrase) }
            } finally {
                passphrase.fill(0)
            }
        }

        override fun checkTxKey(txid: String?, txKey: String?, address: String?): ProofCheck {
            val t = txid.txidBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val k = txKey?.trim()?.takeIf { it.length in 64..4096 && it.length % 64 == 0 && it.all(::isHex) }
                ?.toByteArray(Charsets.US_ASCII) ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val a = address.addressBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            return check(NativeBridge.nativeCheckTxKey(t, k, a))
        }

        override fun checkTxProof(txid: String?, address: String?, message: String?, signature: String?): ProofCheck {
            val t = txid.txidBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val a = address.addressBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val m = message.messageBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val s = signature.proofBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            return check(NativeBridge.nativeCheckTxProof(t, a, m, s))
        }

        override fun checkSpendProof(txid: String?, message: String?, signature: String?): ProofCheck {
            val t = txid.txidBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val m = message.messageBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val s = signature.proofBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            return check(NativeBridge.nativeCheckSpendProof(t, m, s))
        }

        override fun checkReserveProof(address: String?, message: String?, signature: String?): ProofCheck {
            val a = address.addressBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val m = message.messageBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val s = signature.proofBytes() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            return check(NativeBridge.nativeCheckReserveProof(a, m, s))
        }

        override fun verifyData(data: ParcelFileDescriptor?, address: String?, signature: String?): ProofCheck {
            val fd = data?.detachFd() ?: return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            val a = address.addressBytes()
            val s = signature.proofBytes()
            if (a == null || s == null) {
                closeFd(fd)
                return ProofCodec.failedCheck(WalletCodes.INVALID_INPUT)
            }
            return check(NativeBridge.nativeVerifyData(fd, a, s))
        }

        override fun changePassword(oldPassword: ByteArray?, newPassword: ByteArray?): Int {
            try {
                if (oldPassword == null || newPassword == null) return WalletCodes.INVALID_INPUT
                return NativeBridge.nativeChangePassword(oldPassword, newPassword)
            } finally {
                oldPassword?.fill(0)
                newPassword?.fill(0)
            }
        }

        override fun details(): WalletDetails? = NativeBridge.nativeDetails()?.let(ProofCodec::details)

        override fun rescan(setHeight: Boolean, height: Long): Int =
            if (height < 0) WalletCodes.INVALID_INPUT else NativeBridge.nativeRescan(setHeight, height)

        // ---- v14: restore from keys

        override fun restoreFromKeys(password: ByteArray?, address: String?, viewKey: ByteArray?, spendKey: ByteArray?, restoreHeight: Long): Int {
            try {
                val a = address.addressBytes()
                if (password == null || a == null || viewKey == null || viewKey.size != 64 ||
                    spendKey == null || spendKey.size != 64 || restoreHeight < 0
                ) {
                    return WalletCodes.INVALID_INPUT
                }
                return NativeBridge.nativeRestoreFromKeys(password, WALLET_NETWORK.id, a, viewKey, spendKey, restoreHeight)
            } finally {
                password?.fill(0)
                viewKey?.fill(0)
                spendKey?.fill(0)
            }
        }

        // ---- v11: offline signing

        override fun restoreViewOnly(password: ByteArray?, address: String?, viewKey: ByteArray?, restoreHeight: Long): Int {
            try {
                val a = address.addressBytes()
                if (password == null || a == null || viewKey == null || viewKey.size != 64 || restoreHeight < 0) {
                    return WalletCodes.INVALID_INPUT
                }
                return NativeBridge.nativeRestoreViewOnly(password, WALLET_NETWORK.id, a, viewKey, restoreHeight)
            } finally {
                password?.fill(0)
                viewKey?.fill(0)
            }
        }

        override fun exportOutputs(target: ParcelFileDescriptor?): ColdResult =
            cold(target) { fd -> NativeBridge.nativeExportOutputs(fd) }

        override fun importOutputs(data: ParcelFileDescriptor?): ColdResult =
            cold(data) { fd -> NativeBridge.nativeImportOutputs(fd) }

        override fun exportKeyImages(target: ParcelFileDescriptor?): ColdResult =
            cold(target) { fd -> NativeBridge.nativeExportKeyImages(fd) }

        override fun importKeyImages(data: ParcelFileDescriptor?): ColdResult =
            cold(data) { fd -> NativeBridge.nativeImportKeyImages(fd) }

        override fun exportUnsignedTx(password: ByteArray?, target: ParcelFileDescriptor?): Int {
            val fd = target?.detachFd() ?: -1
            try {
                if (password == null || fd < 0) {
                    closeFd(fd)
                    return WalletCodes.INVALID_INPUT
                }
                return NativeBridge.nativeExportUnsignedTx(password, fd)
            } finally {
                password?.fill(0)
            }
        }

        override fun loadUnsignedTx(data: ParcelFileDescriptor?): UnsignedTxSummary {
            val fd = data?.detachFd() ?: -1
            if (fd < 0) return ColdCodec.failedSummary(WalletCodes.INVALID_INPUT)
            val reply = NativeBridge.nativeLoadUnsignedTx(fd) ?: return ColdCodec.failedSummary(WalletCodes.INTERNAL)
            return ColdCodec.summary(reply) ?: run {
                NativeBridge.nativeDiscardUnsignedTx() // never keep a set the app can't see
                ColdCodec.failedSummary(WalletCodes.INTERNAL)
            }
        }

        override fun signUnsignedTx(password: ByteArray?, target: ParcelFileDescriptor?): ColdResult {
            val fd = target?.detachFd() ?: -1
            try {
                if (password == null || fd < 0) {
                    closeFd(fd)
                    return ColdCodec.failed(WalletCodes.INVALID_INPUT)
                }
                val reply = NativeBridge.nativeSignUnsignedTx(password, fd) ?: return ColdCodec.failed(WalletCodes.INTERNAL)
                return ColdCodec.result(reply) ?: ColdCodec.failed(WalletCodes.INTERNAL)
            } finally {
                password?.fill(0)
            }
        }

        override fun discardUnsignedTx() = NativeBridge.nativeDiscardUnsignedTx()

        override fun loadSignedTx(data: ParcelFileDescriptor?): LoadedTx {
            val fd = data?.detachFd() ?: -1
            if (fd < 0) return ColdCodec.failedLoad(WalletCodes.INVALID_INPUT)
            val reply = NativeBridge.nativeLoadSignedTx(fd) ?: return ColdCodec.failedLoad(WalletCodes.INTERNAL)
            return ColdCodec.loaded(reply) ?: run {
                NativeBridge.nativeDiscardTx()
                ColdCodec.failedLoad(WalletCodes.INTERNAL)
            }
        }

        // ---- v13: multisig

        override fun multisigStatus(): MultisigStatus {
            val reply = NativeBridge.nativeMultisigInfo() ?: return MultisigCodec.failedStatus(WalletCodes.INTERNAL)
            return MultisigCodec.status(reply) ?: MultisigCodec.failedStatus(WalletCodes.INTERNAL)
        }

        override fun setMultisigEnabled(password: ByteArray?, enabled: Boolean): Int {
            try {
                if (password == null) return WalletCodes.INVALID_INPUT
                return NativeBridge.nativeSetMultisigEnabled(password, enabled)
            } finally {
                password?.fill(0)
            }
        }

        override fun multisigKexMessage(password: ByteArray?): SecretResult =
            withPassword(password) { pw -> NativeBridge.nativeMultisigKexMessage(pw) }

        override fun multisigRound(password: ByteArray?, threshold: Int, messages: ByteArray?): SecretResult {
            if (messages == null || messages.size > WalletCodes.MAX_MULTISIG_TEXT || threshold < 0) {
                password?.fill(0)
                messages?.fill(0)
                return ProofCodec.failedSecret(WalletCodes.INVALID_INPUT)
            }
            return try {
                withPassword(password) { pw -> NativeBridge.nativeMultisigRound(pw, threshold, messages) }
            } finally {
                messages.fill(0)
            }
        }

        override fun exportMultisigInfo(target: ParcelFileDescriptor?): ColdResult =
            cold(target) { fd -> NativeBridge.nativeExportMultisigInfo(fd) }

        override fun importMultisigInfo(data: ParcelFileDescriptor?): ColdResult =
            cold(data) { fd -> NativeBridge.nativeImportMultisigInfo(fd) }

        override fun loadMultisigTx(data: ParcelFileDescriptor?): MultisigTxSummary {
            val fd = data?.detachFd() ?: -1
            if (fd < 0) return MultisigCodec.failedTx(WalletCodes.INVALID_INPUT)
            val reply = NativeBridge.nativeLoadMultisigTx(fd) ?: return MultisigCodec.failedTx(WalletCodes.INTERNAL)
            return MultisigCodec.txSummary(reply) ?: run {
                NativeBridge.nativeDiscardMultisigTx() // never keep a set the app can't see
                MultisigCodec.failedTx(WalletCodes.INTERNAL)
            }
        }

        override fun signMultisigTx(password: ByteArray?, target: ParcelFileDescriptor?): ColdResult {
            val fd = target?.detachFd() ?: -1
            try {
                if (password == null || fd < 0) {
                    closeFd(fd)
                    return ColdCodec.failed(WalletCodes.INVALID_INPUT)
                }
                val reply = NativeBridge.nativeSignMultisigTx(password, fd) ?: return ColdCodec.failed(WalletCodes.INTERNAL)
                return ColdCodec.result(reply) ?: ColdCodec.failed(WalletCodes.INTERNAL)
            } finally {
                password?.fill(0)
            }
        }

        override fun multisigTxToProposal(): LoadedTx {
            val reply = NativeBridge.nativeMultisigTxToProposal() ?: return ColdCodec.failedLoad(WalletCodes.INTERNAL)
            return ColdCodec.loaded(reply) ?: run {
                NativeBridge.nativeDiscardTx()
                ColdCodec.failedLoad(WalletCodes.INTERNAL)
            }
        }

        override fun discardMultisigTx() = NativeBridge.nativeDiscardMultisigTx()

        override fun clearMultisigKexMessage(): Int = NativeBridge.nativeClearMultisigKexMessage()

        override fun restoreMultisig(password: ByteArray?, seed: ByteArray?, passphrase: ByteArray?, restoreHeight: Long): Int {
            try {
                if (password == null || seed == null || passphrase == null || restoreHeight < 0 ||
                    seed.isEmpty() || seed.size > WalletCodes.MAX_MULTISIG_TEXT
                ) {
                    return WalletCodes.INVALID_INPUT
                }
                return NativeBridge.nativeRestoreMultisig(password, WALLET_NETWORK.id, seed, passphrase, restoreHeight)
            } finally {
                password?.fill(0)
                seed?.fill(0)
                passphrase?.fill(0)
            }
        }

        override fun deleteContact(index: Int, expectedAddress: String?): Int {
            val e = expectedAddress.addressBytes() ?: return WalletCodes.INVALID_INPUT
            return if (index < 0) WalletCodes.INVALID_INPUT else NativeBridge.nativeDeleteContact(index, e)
        }

        override fun setTxNote(txid: String?, note: String?): Int {
            val id = txid?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
                ?: return WalletCodes.INVALID_INPUT
            val n = note?.toByteArray(Charsets.UTF_8)?.takeIf { it.size <= WalletCodes.MAX_NOTE_BYTES && 0.toByte() !in it }
                ?: return WalletCodes.INVALID_INPUT
            return NativeBridge.nativeSetTxNote(id.toByteArray(Charsets.US_ASCII), n)
        }
    }

    private fun closeFd(fd: Int) {
        if (fd >= 0) ParcelFileDescriptor.adoptFd(fd).close()
    }

    private inline fun cold(pfd: ParcelFileDescriptor?, call: (Int) -> ByteArray?): ColdResult {
        val fd = pfd?.detachFd() ?: -1
        if (fd < 0) return ColdCodec.failed(WalletCodes.INVALID_INPUT)
        val reply = call(fd) ?: return ColdCodec.failed(WalletCodes.INTERNAL)
        return ColdCodec.result(reply) ?: ColdCodec.failed(WalletCodes.INTERNAL)
    }

    override fun onCreate() {
        super.onCreate()
        // Fail closed if a manifest change ever drops android:isolatedProcess. The policy
        // build plugin checks this too; this is the runtime backstop.
        if (!Process.isIsolated()) {
            Process.killProcess(Process.myPid())
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private companion object {
        const val MAX_PATH_CHARS = 1024
        const val MAX_REFRESH_BLOCKS = 100_000
        /** About 400 bytes a row: 500 rows stay well under Binder's 1 MiB. */
        const val MAX_PAGE_ROWS = 500
    }
}

/** UTF-8 label bytes within wallet2's limit, or null. */
/** Runs [call] with the password, which is zeroed afterwards; null from [call] means invalid input. */
private inline fun withPassword(password: ByteArray?, onInvalid: () -> Unit = {}, call: (ByteArray) -> ByteArray?): SecretResult {
    if (password == null) {
        onInvalid()
        return ProofCodec.failedSecret(WalletCodes.INVALID_INPUT)
    }
    return try {
        val reply = call(password)
        if (reply == null) ProofCodec.failedSecret(WalletCodes.INVALID_INPUT)
        else ProofCodec.secret(reply) ?: ProofCodec.failedSecret(WalletCodes.INTERNAL)
    } finally {
        password.fill(0)
    }
}

private fun check(reply: ByteArray?): ProofCheck =
    reply?.let(ProofCodec::check) ?: ProofCodec.failedCheck(WalletCodes.INTERNAL)

private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

private fun String?.txidBytes(): ByteArray? =
    this?.trim()?.takeIf { it.length == 64 && it.all(::isHex) }?.lowercase()?.toByteArray(Charsets.US_ASCII)

private fun String?.messageBytes(): ByteArray? =
    this?.toByteArray(Charsets.UTF_8)?.takeIf { it.size <= WalletCodes.MAX_PROOF_MESSAGE_BYTES && 0.toByte() !in it }

private fun String?.proofBytes(): ByteArray? =
    this?.trim()?.takeIf { it.length in 1..WalletCodes.MAX_PROOF_CHARS && it.none { c -> c.isISOControl() } }
        ?.toByteArray(Charsets.UTF_8)

private fun String?.addressBytes(): ByteArray? =
    this?.takeIf { it.length in 1..WalletCodes.MAX_ADDRESS_CHARS && '\u0000' !in it }?.toByteArray(Charsets.UTF_8)

private fun String?.labelBytes(): ByteArray? =
    this?.toByteArray(Charsets.UTF_8)?.takeIf { it.size <= WalletCodes.MAX_LABEL_BYTES && 0.toByte() !in it }
