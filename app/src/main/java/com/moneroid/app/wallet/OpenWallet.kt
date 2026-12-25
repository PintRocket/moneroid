package com.moneroid.app.wallet

import com.moneroid.wallet.ipc.IWalletService
import com.moneroid.wallet.ipc.WalletAccount
import com.moneroid.wallet.ipc.WalletContact
import com.moneroid.wallet.ipc.WalletSubaddress
import com.moneroid.wallet.ipc.WalletTx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The open wallet as last read. Screens show this instead of asking the wallet process, which
 * is busy during a sync step: with a slow node that takes minutes, and nothing here needs a node.
 */
data class OpenWallet(
    val entry: WalletEntry,
    val accounts: List<WalletAccount>,
    /** By account index. */
    val activity: Map<Int, AccountActivity> = emptyMap(),
    val contacts: List<WalletContact> = emptyList(),
)

data class AccountActivity(val history: AccountHistory, val subaddresses: List<WalletSubaddress>)

/** Newest first; [truncated] if there are more than [MAX_HISTORY_ROWS]. */
data class AccountHistory(val walletHeight: Long, val rows: List<WalletTx>, val truncated: Boolean)

/** Call with the session's lock held. */
internal suspend fun IWalletService.readWallet(entry: WalletEntry): OpenWallet = withContext(Dispatchers.IO) {
    val accounts = accounts()?.toList().orEmpty()
    val activity = accounts.associate {
        it.index to AccountActivity(readHistory(it.index), subaddresses(it.index)?.toList().orEmpty())
    }
    OpenWallet(entry, accounts, activity, contacts()?.toList().orEmpty())
}

internal fun IWalletService.readHistory(account: Int): AccountHistory {
    val height = walletHeight()
    val rows = ArrayList<WalletTx>()
    while (rows.size < MAX_HISTORY_ROWS) {
        val page = history(account, rows.size, IPC_PAGE_ROWS) ?: break
        rows.addAll(page)
        if (page.size < IPC_PAGE_ROWS) break
    }
    return AccountHistory(height, rows, truncated = rows.size >= MAX_HISTORY_ROWS)
}

/** Rows per call to the wallet process (WalletService.MAX_PAGE_ROWS). */
internal const val IPC_PAGE_ROWS = 500
internal const val MAX_HISTORY_ROWS = 20_000
