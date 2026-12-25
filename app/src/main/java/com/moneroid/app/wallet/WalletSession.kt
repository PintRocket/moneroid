package com.moneroid.app.wallet

import android.content.ContentResolver
import android.os.RemoteException
import android.os.SystemClock
import android.provider.Settings
import com.moneroid.app.WalletClient
import com.moneroid.core.wallet.AttemptPolicy
import com.moneroid.core.wallet.SendRules
import com.moneroid.storage.SecretStore
import com.moneroid.wallet.ipc.IWalletService
import com.moneroid.wallet.ipc.PaymentRequest
import com.moneroid.wallet.ipc.TxProposal
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletContact
import com.moneroid.wallet.ipc.WalletDetails
import com.moneroid.wallet.ipc.WalletOutput
import java.io.IOException
import java.io.InputStream
import java.nio.CharBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A wallet in the list. [id] names its files; [name] is what the user typed. */
data class WalletEntry(val id: String, val name: String)

sealed interface UnlockResult {
    data object Ok : UnlockResult
    /** Wrong password; the next attempt is allowed after [delaySeconds]. */
    data class WrongPassword(val delaySeconds: Long) : UnlockResult
    data class Wait(val remainingSeconds: Long) : UnlockResult
    data class Failed(val code: Int) : UnlockResult
}

/**
 * The app's side of the one open wallet. Owns the wallet list, the stored files and the
 * per-wallet attempt counters; the isolated process owns the wallet itself.
 *
 * Storage (docs/ARCHITECTURE.md "Keys at rest"): each wallet is a
 * standard wallet2 keys file + cache, encrypted by wallet2 with the wallet's own password,
 * stored through [SecretStore] (Keystore layer). Files: `w-<id>`,
 * `attempts-<id>`; the list is `wallets`.
 */
class WalletSession(
    private val client: WalletClient,
    store: SecretStore,
    private val resolver: ContentResolver,
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    internal val files = WalletStore(store)

    private val _wallets = MutableStateFlow<List<WalletEntry>?>(null) // null: not loaded yet
    val wallets: StateFlow<List<WalletEntry>?> = _wallets.asStateFlow()

    /** The stored wallet list can't be read. Nothing is written then. */
    private val _storageFailed = MutableStateFlow(false)
    val storageFailed: StateFlow<Boolean> = _storageFailed.asStateFlow()

    /** The wallet a launch goes straight to, kept across runs (set before [wallets]); see [close]. */
    @Volatile var selectedId: String? = null
        private set

    /**
     * True while the open wallet has blocks left to sync (set by SyncController).
     * Backgrounding then waits for the sync to end before locking.
     */
    val syncing = MutableStateFlow(false)

    /**
     * Called whenever the open wallet goes away (lock, exit, auto-lock, wallet process
     * death). The app goes offline then: consent lasts one unlocked session (docs/CONSENT.md).
     */
    @Volatile var onClosed: () -> Unit = {}

    private val _open = MutableStateFlow<OpenWallet?>(null)
    val open: StateFlow<OpenWallet?> = _open.asStateFlow()

    /** True while [close] saves and closes the wallet, whoever asked for it (Lock, Exit, auto-lock). */
    private val _closing = MutableStateFlow(false)
    val closing: StateFlow<Boolean> = _closing.asStateFlow()

    /** Created but not saved until the seed check passes. */
    private var pendingName: String? = null

    /**
     * The new wallet's seed, kept here (not in saved instance state, which can be written
     * to disk) so the create flow survives a configuration change. Cleared when the flow
     * ends.
     */
    @Volatile var pendingSeed: String? = null
        private set

    /** Set by [createMultisig]: the shell opens Advanced › Multisig once. */
    @Volatile var openMultisigSetup: Boolean = false

    init {
        scope.launch {
            val list = try {
                files.list()
            } catch (_: IOException) {
                _storageFailed.value = true // never an empty list: the next wallet would overwrite it
                return@launch
            }
            selectedId = files.selected(list)
            _wallets.value = list
            // If the wallet process dies, its wallet is gone: show the lock screen again.
            client.status.collect {
                if (it !is WalletClient.Status.Connected && _open.value != null) {
                    _open.value = null
                    onClosed()
                }
            }
        }
    }

    internal fun svc(): IWalletService = client.service ?: throw ServiceGone()

    private class ServiceGone : Exception()

    // ---- Create: create → (show seed, check 3 words) → confirmCreated, or discardCreated.

    /** Returns the new wallet's seed words, or a WalletCodes error. Nothing is stored yet. */
    /**
     * [passphrase]: optional seed passphrase (empty = none). With one, the returned words
     * are the seed encrypted with it, as Monero GUI's "seed offset passphrase".
     */
    suspend fun create(name: String, password: CharArray, passphrase: CharArray): Result<String> = locked {
        val pw = utf8(password)
        val pp = utf8(passphrase)
        try {
            val st = withContext(Dispatchers.IO) { svc().createWallet(pw, SEED_LANGUAGE) }
            if (st != WalletCodes.OK) return@locked Result.failure(WalletError(st))
            val words = withContext(Dispatchers.IO) { svc().seedWithPassphrase(pw, pp) }
            if (words == null) {
                closeLocked()
                return@locked Result.failure(WalletError(WalletCodes.INTERNAL))
            }
            pendingName = name
            val seed = String(words, Charsets.UTF_8).also { words.fill(0) }
            pendingSeed = seed
            Result.success(seed)
        } finally {
            pw.fill(0)
            pp.fill(0)
        }
    }

    suspend fun confirmCreated(): Int = locked {
        val name = pendingName ?: return@locked WalletCodes.NO_WALLET
        pendingName = null
        pendingSeed = null
        addAndSave(name)
    }

    suspend fun discardCreated(): Unit = locked {
        pendingName = null
        pendingSeed = null
        closeLocked()
    }

    // ---- Restore

    suspend fun restore(name: String, seed: CharArray, passphrase: CharArray, height: Long, password: CharArray): Int = locked {
        val pw = utf8(password)
        val s = utf8(seed)
        val pp = utf8(passphrase)
        val st = try {
            withContext(Dispatchers.IO) { svc().restoreWalletWithPassphrase(pw, s, pp, height) }
        } finally {
            pw.fill(0)
            s.fill(0)
            pp.fill(0)
        }
        if (st != WalletCodes.OK) return@locked st
        addAndSave(name)
    }

    internal suspend fun addAndSave(name: String): Int {
        if (!validName(name)) {
            closeLocked()
            return WalletCodes.INVALID_INPUT
        }
        val entry = WalletEntry(files.newId(), name)
        val st = saveLocked(entry)
        if (st != WalletCodes.OK) {
            closeLocked()
            return st
        }
        files.writeAttempts(entry.id, WalletStore.Attempts(0, 0, bootCount()))
        val list = (_wallets.value ?: emptyList()) + entry
        files.writeList(list)
        _wallets.value = list
        select(entry.id)
        _open.value = svc().readWallet(entry)
        return WalletCodes.OK
    }

    suspend fun restoreViewOnly(name: String, address: String, viewKey: CharArray, height: Long, password: CharArray): Int = locked {
        val pw = utf8(password)
        val vk = utf8(viewKey)
        val st = try {
            withContext(Dispatchers.IO) { svc().restoreViewOnly(pw, address, vk, height) }
        } finally {
            pw.fill(0)
            vk.fill(0)
        }
        if (st != WalletCodes.OK) return@locked st
        addAndSave(name)
    }

    /** Full wallet from address + secret view and spend keys (Restore › Keys). */
    suspend fun restoreFromKeys(name: String, address: String, viewKey: CharArray, spendKey: CharArray, height: Long, password: CharArray): Int = locked {
        val pw = utf8(password)
        val vk = utf8(viewKey)
        val sk = utf8(spendKey)
        val st = try {
            withContext(Dispatchers.IO) { svc().restoreFromKeys(pw, address, vk, sk, height) }
        } finally {
            pw.fill(0)
            vk.fill(0)
            sk.fill(0)
        }
        if (st != WalletCodes.OK) return@locked st
        addAndSave(name)
    }

    /**
     * A new wallet made only for multisig (never an existing one): its own
     * seed is never shown, since the key exchange replaces its keys. The switch is turned on.
     */
    suspend fun createMultisig(name: String, password: CharArray): Int = locked {
        val pw = utf8(password)
        try {
            var st = withContext(Dispatchers.IO) { svc().createWallet(pw.copyOf(), SEED_LANGUAGE) }
            if (st != WalletCodes.OK) return@locked st
            st = withContext(Dispatchers.IO) { svc().setMultisigEnabled(pw.copyOf(), true) }
            if (st != WalletCodes.OK) {
                closeLocked()
                return@locked st
            }
            openMultisigSetup = true
            addAndSave(name)
        } finally {
            pw.fill(0)
        }
    }

    suspend fun restoreMultisig(name: String, seed: CharArray, passphrase: CharArray, height: Long, password: CharArray): Int = locked {
        val pw = utf8(password)
        val s = utf8(seed)
        val pp = utf8(passphrase)
        val st = try {
            withContext(Dispatchers.IO) { svc().restoreMultisig(pw, s, pp, height) }
        } finally {
            pw.fill(0)
            s.fill(0)
            pp.fill(0)
        }
        if (st != WalletCodes.OK) return@locked st
        addAndSave(name)
    }

    // ---- Open and lock

    suspend fun unlock(entry: WalletEntry, password: CharArray): UnlockResult = locked {
        val now = SystemClock.elapsedRealtime()
        val boot = bootCount()
        var a = files.readAttempts(entry.id) ?: WalletStore.Attempts(AttemptPolicy.FREE_ATTEMPTS + 1, 0, boot)
        // After a reboot the elapsed clock restarts: the full delay starts again.
        if (a.boot != boot) a = a.copy(notBefore = now + AttemptPolicy.delaySeconds(a.failures) * 1000, boot = boot)
        if (a.notBefore > now) return@locked UnlockResult.Wait((a.notBefore - now + 999) / 1000)

        // Count the attempt before making it, so killing the app mid-attempt doesn't save one.
        val counted = a.copy(failures = a.failures + 1)
        files.writeAttempts(entry.id, counted)
        val pw = utf8(password)
        val st = try {
            files.readWallet(entry.id) { keys, cache -> openWithPipes(pw, keys, cache) }
        } finally {
            pw.fill(0)
        }
        when (st) {
            null -> UnlockResult.Failed(WalletCodes.CORRUPT) // no files
            WalletCodes.OK -> {
                files.writeAttempts(entry.id, WalletStore.Attempts(0, 0, boot))
                select(entry.id)
                _open.value = svc().readWallet(entry)
                UnlockResult.Ok
            }
            WalletCodes.WRONG_PASSWORD -> {
                val d = AttemptPolicy.delaySeconds(counted.failures)
                files.writeAttempts(entry.id, counted.copy(notBefore = SystemClock.elapsedRealtime() + d * 1000))
                UnlockResult.WrongPassword(d)
            }
            else -> UnlockResult.Failed(st)
        }
    }

    private suspend fun select(id: String?) {
        if (id != null) files.select(id) else files.clearSelected()
        selectedId = id
    }

    /**
     * Saves and closes the wallet. After Lock, auto-lock or leaving the app it stays selected, so
     * the next launch asks for its password at once; [exit] shows the first screen instead.
     */
    suspend fun close(exit: Boolean = false): Int {
        _closing.value = true
        try {
            // Ask a running sync step to end first: it holds the lock until it returns.
            stopRefresh()
            // Nor wait for the node's answer. Only for a sync step: a payment being sent must finish.
            if (refreshing) onClosed()
            return locked {
                val o = _open.value ?: return@locked WalletCodes.OK
                val st = saveLocked(o.entry)
                if (exit) select(null)
                closeLocked()
                st
            }
        } finally {
            _closing.value = false
        }
    }

    // ---- Sync (SyncController)

    data class RefreshResult(val status: Int, val wallet: Long, val daemon: Long, val fetched: Long)

    /**
     * One sync step; null if no wallet is open or the wallet process is gone. [trusted]:
     * the tapped node is marked trusted (wallet2's trusted daemon), set before every step.
     */
    suspend fun refresh(maxBlocks: Int, trusted: Boolean): RefreshResult? = locked {
        if (_open.value == null) return@locked null
        refreshing = true
        val r = try {
            withContext(Dispatchers.IO) {
                val s = svc()
                s.setTrustedDaemon(trusted)
                s.refresh(maxBlocks)
            }
        } finally {
            refreshing = false
        }
        if (r == null || r.size != 4) RefreshResult(WalletCodes.INTERNAL, 0, 0, 0)
        else RefreshResult(r[0].toInt(), r[1], r[2], r[3])
    }

    /** True while a [refresh] step holds the lock. */
    @Volatile private var refreshing = false

    /** Returns at once; a running [refresh] step ends soon after. */
    suspend fun stopRefresh() {
        withContext(Dispatchers.IO) { runCatching { client.service?.stopRefresh() } }
    }

    suspend fun reloadAccounts(): Unit = locked {
        val o = _open.value ?: return@locked
        accountsChanged(o)
    }

    private val _revision = MutableStateFlow(0L)

    /**
     * Goes up whenever wallet data may have changed (a sync step, a new subaddress, a
     * note). Screens showing something that isn't in [OpenWallet] reload on it.
     */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    suspend fun saveOpen(): Int = locked {
        val o = _open.value ?: return@locked WalletCodes.NO_WALLET
        saveLocked(o.entry)
    }

    // ---- Accounts

    suspend fun addAccount(label: String): Int = locked { change { svc().addAccount(label) } }

    suspend fun setAccountLabel(index: Int, label: String): Int = locked { change { svc().setAccountLabel(index, label) } }

    private suspend fun change(call: () -> Int): Int {
        val o = _open.value ?: return WalletCodes.NO_WALLET
        val st = withContext(Dispatchers.IO) { call() }
        if (st != WalletCodes.OK) return st
        accountsChanged(o)
        return saveLocked(o.entry)
    }

    // ---- Receive

    suspend fun addSubaddress(account: Int, label: String): Int = locked { change { svc().addSubaddress(account, label) } }

    suspend fun setSubaddressLabel(account: Int, index: Int, label: String): Int =
        locked { change { svc().setSubaddressLabel(account, index, label) } }

    /** monero: URI, or null if the wallet refused the inputs. */
    suspend fun paymentUri(account: Int, index: Int, amount: Long, description: String, name: String): String? = locked {
        if (_open.value == null) return@locked null
        withContext(Dispatchers.IO) { svc().paymentUri(account, index, amount, description, name) }
    }

    /** Read now, unlike [OpenWallet.activity]: also has what arrived since the last block. Null if no wallet. */
    suspend fun history(account: Int): AccountHistory? = locked {
        if (_open.value == null) null else withContext(Dispatchers.IO) { svc().readHistory(account) }
    }

    suspend fun setTxNote(txid: String, note: String): Int = locked { change { svc().setTxNote(txid, note) } }

    // ---- Contacts: the wallet's own address book, saved with the wallet.

    suspend fun addContact(address: String, name: String): Int = locked { change { svc().addContact(address, name) } }

    suspend fun setContact(c: WalletContact, address: String, name: String): Int =
        locked { change { svc().setContact(c.index, c.address, address, name) } }

    suspend fun deleteContact(c: WalletContact): Int = locked { change { svc().deleteContact(c.index, c.address) } }

    // ---- Send

    suspend fun maxRecipients(): Int = locked { withContext(Dispatchers.IO) { svc().maxRecipients() } }

    /** WalletCodes.ADDRESS_* bits; 0 if invalid or no wallet. */
    suspend fun addressInfo(address: String): Int = locked {
        if (_open.value == null) 0 else withContext(Dispatchers.IO) { svc().addressInfo(address) }
    }

    suspend fun parseUri(uri: String): PaymentRequest? = locked {
        if (_open.value == null) null else withContext(Dispatchers.IO) { svc().parseUri(uri) }
    }

    /** Builds the transactions; nothing is sent until [commitTx]. Reaches the node. */
    /** [inputs]: output public keys the transactions may spend (coin control); empty = wallet2 chooses. */
    suspend fun createTx(
        account: Int, dests: List<SendRules.Dest>, sweepAll: Boolean, priority: Int, inputs: Collection<String> = emptyList(),
    ): TxProposal = locked {
        withContext(Dispatchers.IO) {
            svc().createTxFrom(
                account, dests.map { it.address }.toTypedArray(), dests.map { it.amount }.toLongArray(), sweepAll, priority,
                inputs.toTypedArray(),
            )
        }
    }

    /** The account's unspent outputs, newest first (Send › Advanced › Outputs). */
    suspend fun outputs(account: Int): List<WalletOutput>? = locked {
        if (_open.value == null) return@locked null
        withContext(Dispatchers.IO) {
            val s = svc()
            val rows = ArrayList<WalletOutput>()
            do {
                val page = s.outputs(account, rows.size, IPC_PAGE_ROWS) ?: return@withContext null
                rows.addAll(page)
            } while (page.size == IPC_PAGE_ROWS)
            rows.distinctBy { it.publicKey } // a block found between two pages shifts the rows
        }
    }

    data class CommitResult(val status: Int, val sent: Int) {
        /**
         * The node may have passed the payment on although it gave no usable answer, so it must
         * not be called unsent: sending again could pay twice.
         */
        val maybeSent: Boolean get() = status == WalletCodes.NETWORK || status == WalletCodes.INTERNAL
    }

    /** Seconds before the next password prompt (send, proofs, signing, keys) is allowed; 0 = now. */
    fun passwordWait(): Long = ((promptNotBefore - SystemClock.elapsedRealtime()) / 1000).coerceAtLeast(0)

    // Wrong passwords at in-wallet prompts, for this open wallet only (AttemptPolicy delays, in memory).
    private var promptFailures = 0
    private var promptNotBefore = 0L

    /**
     * Checks [password] in the wallet process, sends the proposal, then saves the wallet so
     * the record of what was sent persists. WRONG_PASSWORD keeps the proposal.
     */
    suspend fun commitTx(password: CharArray, description: String): CommitResult = locked {
        val o = _open.value ?: return@locked CommitResult(WalletCodes.NO_WALLET, 0)
        if (passwordWait() > 0) return@locked CommitResult(WalletCodes.WRONG_PASSWORD, 0)
        val pw = utf8(password)
        val r = try {
            withContext(Dispatchers.IO) { svc().commitTxWithPassword(pw, description) }
        } finally {
            pw.fill(0)
        }
        val result = if (r == null || r.size != 2) CommitResult(WalletCodes.INTERNAL, 0) else CommitResult(r[0], r[1])
        if (result.status == WalletCodes.WRONG_PASSWORD) {
            promptFailures++
            promptNotBefore = SystemClock.elapsedRealtime() + AttemptPolicy.delaySeconds(promptFailures) * 1000
        } else {
            promptFailures = 0
        }
        if (result.sent > 0) {
            accountsChanged(o)
            saveLocked(o.entry)
        }
        result
    }

    /** Counts a WRONG_PASSWORD from any in-wallet prompt; resets on success. */
    internal fun notePrompt(status: Int) {
        if (status == WalletCodes.WRONG_PASSWORD) {
            promptFailures++
            promptNotBefore = SystemClock.elapsedRealtime() + AttemptPolicy.delaySeconds(promptFailures) * 1000
        } else if (status == WalletCodes.OK) {
            promptFailures = 0
        }
    }

    // ---- Settings › Wallet

    suspend fun details(): WalletDetails? = locked {
        if (_open.value == null) null else withContext(Dispatchers.IO) { svc().details() }
    }

    /** Checks [old] in the wallet process, then saves the wallet with the new password. */
    suspend fun changePassword(old: CharArray, new: CharArray): Int = locked {
        val o = _open.value ?: return@locked WalletCodes.NO_WALLET.also { old.fill('\u0000'); new.fill('\u0000') }
        if (passwordWait() > 0) return@locked WalletCodes.WRONG_PASSWORD.also { old.fill('\u0000'); new.fill('\u0000') }
        val a = utf8(old)
        val b = utf8(new)
        try {
            val st = withContext(Dispatchers.IO) { svc().changePassword(a, b) }
            notePrompt(st)
            if (st != WalletCodes.OK) return@locked st
            val saved = saveLocked(o.entry)
            // Not stored: the open wallet goes back to the password its files still have.
            if (saved != WalletCodes.OK) withContext(Dispatchers.IO) { svc().changePassword(b, a) }
            saved
        } finally {
            a.fill(0)
            b.fill(0)
        }
    }

    /** Soft rescan, optionally from a new restore height; sync picks it up at once. */
    suspend fun rescan(newHeight: Long?): Int = locked {
        val o = _open.value ?: return@locked WalletCodes.NO_WALLET
        val st = withContext(Dispatchers.IO) { svc().rescan(newHeight != null, newHeight ?: 0) }
        if (st != WalletCodes.OK) return@locked st
        accountsChanged(o)
        val saved = saveLocked(o.entry)
        wake.tryEmit(Unit)
        saved
    }

    /** SyncController waits on this between polls, so a rescan starts without delay. */
    val wake = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Renames the open wallet in the wallet list (the files keep their ids). */
    suspend fun renameOpen(name: String): Int = locked {
        val o = _open.value ?: return@locked WalletCodes.NO_WALLET
        val n = name.trim()
        if (!validName(n)) return@locked WalletCodes.INVALID_INPUT
        val list = files.list().map { if (it.id == o.entry.id) it.copy(name = n) else it }
        files.writeList(list)
        _wallets.value = list
        _open.value = o.copy(entry = o.entry.copy(name = n))
        WalletCodes.OK
    }

    /**
     * Deletes the open wallet after checking its password: closes it, then removes its files,
     * attempt counter and list entry. There is no undo; the seed is the only way back.
     */
    suspend fun deleteOpen(password: CharArray): Int {
        stopRefresh()
        return locked {
            val o = _open.value ?: return@locked WalletCodes.NO_WALLET.also { password.fill('\u0000') }
            if (passwordWait() > 0) return@locked WalletCodes.WRONG_PASSWORD.also { password.fill('\u0000') }
            val pw = utf8(password)
            // keys() is the cheapest call that checks the password; its text is dropped at once.
            val r = try { withContext(Dispatchers.IO) { svc().keys(pw) } } finally { pw.fill(0) }
            r.text?.fill(0)
            notePrompt(r.status)
            if (r.status != WalletCodes.OK) return@locked r.status
            closeLocked()
            select(null)
            files.delete(o.entry.id)
            val list = files.list().filter { it.id != o.entry.id }
            files.writeList(list)
            _wallets.value = list
            WalletCodes.OK
        }
    }

    suspend fun discardTx(): Unit = locked {
        withContext(Dispatchers.IO) { runCatching { client.service?.discardTx() } }
    }

    /** For a screen that is going away: drops an unsent proposal after it. */
    fun discardTxLater() {
        scope.launch { runCatching { discardTx() } }
    }

    // ---- Internals (call with the mutex held). Internal ones serve the WalletSession*.kt extensions.

    internal suspend fun <T> locked(block: suspend () -> T): T = mutex.withLock {
        try {
            block()
        } catch (e: RemoteException) {
            throw WalletError(WalletCodes.INTERNAL, e)
        } catch (e: ServiceGone) {
            throw WalletError(WalletCodes.NO_WALLET, e)
        } catch (e: IOException) { // storage full or unreadable
            throw WalletError(WalletCodes.IO_ERROR, e)
        }
    }

    /** After a change to anything in [OpenWallet]. */
    internal suspend fun accountsChanged(o: OpenWallet) {
        _open.value = svc().readWallet(o.entry)
        _revision.value++
    }

    private suspend fun closeLocked() {
        withContext(Dispatchers.IO) { client.service?.closeWallet() }
        _open.value = null
        onClosed()
    }

    private fun bootCount(): Int = Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, -1)

    companion object {
        const val SEED_LANGUAGE = "English"
        const val MAX_NAME_CHARS = 64

        /** UTF-8 without going through String; the CharArray is zeroed. */
        fun utf8(chars: CharArray): ByteArray {
            val bb = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(chars))
            val out = ByteArray(bb.remaining()).also { bb.get(it) }
            if (bb.hasArray()) bb.array().fill(0)
            chars.fill('\u0000')
            return out
        }

        /** Reads to EOF; null if more than [max] bytes. */
        fun readUpTo(input: InputStream, max: Int): ByteArray? {
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                if (buf.size() + n > max) return null
                buf.write(chunk, 0, n)
            }
            return buf.toByteArray()
        }

        /** Wallet names: 1–64 characters, no line breaks or tabs (the list format). */
        fun validName(name: String): Boolean =
            name.isNotBlank() && name.length <= MAX_NAME_CHARS && name.none { it == '\n' || it == '\r' || it == '\t' }
    }
}

class WalletError(val code: Int, cause: Throwable? = null) : Exception("wallet error $code", cause)
