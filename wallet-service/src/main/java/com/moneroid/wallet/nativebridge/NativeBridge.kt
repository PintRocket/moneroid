package com.moneroid.wallet.nativebridge

/**
 * The only door into native code. Loaded in the isolated ":wallet" process only.
 * Native API version is checked on first use; a mismatch is a packaging bug and fails hard.
 */
internal object NativeBridge {
    const val API_VERSION: Int = 18

    init {
        System.loadLibrary("moneroidjni")
        check(nativeApiVersion() == API_VERSION) { "native API version mismatch" }
    }

    /** 0 = sandbox holds. Otherwise a bitmask of [ProbeLeak] values; -1 = invalid input. */
    fun probeIsolation(appFilesDir: String?): Int =
        nativeProbeIsolation(appFilesDir?.toByteArray(Charsets.UTF_8))

    // ---- Wallet session (wallet_jni.cpp). fds are handed over: native code closes them.
    @JvmStatic external fun nativeCreateWallet(password: ByteArray, nettype: Int, language: ByteArray): Int
    @JvmStatic external fun nativeRestoreWallet(password: ByteArray, nettype: Int, seed: ByteArray, passphrase: ByteArray, height: Long): Int
    @JvmStatic external fun nativeOpenWallet(password: ByteArray, nettype: Int, keysFd: Int, cacheFd: Int): Int
    @JvmStatic external fun nativeSaveWallet(fd: Int): Int
    @JvmStatic external fun nativeSeed(password: ByteArray, passphrase: ByteArray, status: IntArray): ByteArray?
    @JvmStatic external fun nativeAccounts(): ByteArray?
    @JvmStatic external fun nativeAddAccount(label: ByteArray): Int
    @JvmStatic external fun nativeSetAccountLabel(index: Int, label: ByteArray): Int
    @JvmStatic external fun nativeCloseWallet()

    // ---- Sync (v4). nativeRefresh blocks on the network: never on the main thread.
    @JvmStatic external fun nativeAttachTransport(transport: NativeTransport): Boolean
    /** [status, walletHeight, daemonHeight, blocksFetched]. */
    @JvmStatic external fun nativeRefresh(maxBlocks: Int): LongArray?
    @JvmStatic external fun nativeStopRefresh()
    @JvmStatic external fun nativeSetTrustedDaemon(trusted: Boolean)

    // ---- Receive (v6). Encodings: see wallet_jni.cpp.
    @JvmStatic external fun nativeSubaddresses(account: Int): ByteArray?
    @JvmStatic external fun nativeAddSubaddress(account: Int, label: ByteArray): Int
    @JvmStatic external fun nativeSetSubaddressLabel(account: Int, index: Int, label: ByteArray): Int
    @JvmStatic external fun nativePaymentUri(account: Int, index: Int, amount: Long, description: ByteArray, name: ByteArray, status: IntArray): ByteArray?
    @JvmStatic external fun nativeHistory(account: Int): ByteArray?
    @JvmStatic external fun nativeSetTxNote(txid: ByteArray, note: ByteArray): Int
    @JvmStatic external fun nativeWalletHeight(): Long

    // ---- Send (v7). Encodings: see wallet_jni.cpp.
    @JvmStatic external fun nativeMaxRecipients(): Int
    @JvmStatic external fun nativeAddressInfo(address: ByteArray): Int
    @JvmStatic external fun nativeParseUri(uri: ByteArray): ByteArray?
    @JvmStatic external fun nativeOutputs(account: Int): ByteArray?
    @JvmStatic external fun nativeCreateTx(account: Int, request: ByteArray, sweepAll: Boolean, priority: Int): ByteArray?
    @JvmStatic external fun nativeCommitTx(password: ByteArray, description: ByteArray, out: IntArray): Int
    @JvmStatic external fun nativeDiscardTx()

    // ---- v9 contacts (wallet2 address book)
    @JvmStatic external fun nativeContacts(): ByteArray?
    @JvmStatic external fun nativeAddContact(address: ByteArray, name: ByteArray): Int
    @JvmStatic external fun nativeSetContact(index: Int, expected: ByteArray, address: ByteArray, name: ByteArray): Int
    @JvmStatic external fun nativeDeleteContact(index: Int, expected: ByteArray): Int

    // ---- v10: Secret / Check replies (wallet_jni.cpp), decoded by ProofCodec.
    @JvmStatic external fun nativeTxKey(password: ByteArray, txid: ByteArray): ByteArray?
    @JvmStatic external fun nativeTxProof(password: ByteArray, txid: ByteArray, address: ByteArray, message: ByteArray): ByteArray?
    @JvmStatic external fun nativeSpendProof(password: ByteArray, txid: ByteArray, message: ByteArray): ByteArray?
    @JvmStatic external fun nativeReserveProof(password: ByteArray, all: Boolean, account: Int, amount: Long, message: ByteArray): ByteArray?
    /** Takes ownership of [dataFd]. */
    @JvmStatic external fun nativeSignData(password: ByteArray, dataFd: Int, viewKey: Boolean): ByteArray?

    // v11: offline signing. Fds are owned (closed) by the native side.
    @JvmStatic external fun nativeRestoreFromKeys(password: ByteArray, nettype: Int, address: ByteArray, viewKey: ByteArray, spendKey: ByteArray, height: Long): Int
    @JvmStatic external fun nativeRestoreViewOnly(password: ByteArray, nettype: Int, address: ByteArray, viewKey: ByteArray, height: Long): Int
    @JvmStatic external fun nativeExportOutputs(fd: Int): ByteArray?
    @JvmStatic external fun nativeImportOutputs(fd: Int): ByteArray?
    @JvmStatic external fun nativeExportKeyImages(fd: Int): ByteArray?
    @JvmStatic external fun nativeImportKeyImages(fd: Int): ByteArray?
    @JvmStatic external fun nativeExportUnsignedTx(password: ByteArray, fd: Int): Int
    @JvmStatic external fun nativeLoadUnsignedTx(fd: Int): ByteArray?
    @JvmStatic external fun nativeSignUnsignedTx(password: ByteArray, fd: Int): ByteArray?
    @JvmStatic external fun nativeDiscardUnsignedTx()
    @JvmStatic external fun nativeLoadSignedTx(fd: Int): ByteArray?
    @JvmStatic external fun nativeKeys(password: ByteArray): ByteArray?
    @JvmStatic external fun nativeSeedChecked(password: ByteArray, passphrase: ByteArray): ByteArray?
    @JvmStatic external fun nativeCheckTxKey(txid: ByteArray, key: ByteArray, address: ByteArray): ByteArray?
    @JvmStatic external fun nativeCheckTxProof(txid: ByteArray, address: ByteArray, message: ByteArray, signature: ByteArray): ByteArray?
    @JvmStatic external fun nativeCheckSpendProof(txid: ByteArray, message: ByteArray, signature: ByteArray): ByteArray?
    @JvmStatic external fun nativeCheckReserveProof(address: ByteArray, message: ByteArray, signature: ByteArray): ByteArray?
    /** Takes ownership of [dataFd]. */
    @JvmStatic external fun nativeVerifyData(dataFd: Int, address: ByteArray, signature: ByteArray): ByteArray?
    @JvmStatic external fun nativeChangePassword(oldPassword: ByteArray, newPassword: ByteArray): Int
    @JvmStatic external fun nativeDetails(): ByteArray?
    @JvmStatic external fun nativeRescan(setHeight: Boolean, height: Long): Int
    @JvmStatic external fun nativeMultisigInfo(): ByteArray?
    @JvmStatic external fun nativeSetMultisigEnabled(password: ByteArray, enabled: Boolean): Int
    @JvmStatic external fun nativeMultisigKexMessage(password: ByteArray): ByteArray?
    @JvmStatic external fun nativeMultisigRound(password: ByteArray, threshold: Int, messages: ByteArray): ByteArray?
    @JvmStatic external fun nativeExportMultisigInfo(fd: Int): ByteArray?
    @JvmStatic external fun nativeImportMultisigInfo(fd: Int): ByteArray?
    @JvmStatic external fun nativeLoadMultisigTx(fd: Int): ByteArray?
    @JvmStatic external fun nativeSignMultisigTx(password: ByteArray, fd: Int): ByteArray?
    @JvmStatic external fun nativeMultisigTxToProposal(): ByteArray?
    @JvmStatic external fun nativeDiscardMultisigTx()

    @JvmStatic external fun nativeClearMultisigKexMessage(): Int
    @JvmStatic external fun nativeRestoreMultisig(password: ByteArray, nettype: Int, seed: ByteArray, passphrase: ByteArray, height: Long): Int

    @JvmStatic private external fun nativeApiVersion(): Int
    @JvmStatic private external fun nativeProbeIsolation(path: ByteArray?): Int
}

/** Mirrors isolation_probe.h. */
internal object ProbeLeak {
    const val INET_SOCKET: Int = 1
    const val INET6_SOCKET: Int = 2
    const val APP_FILES_READ: Int = 4
}
