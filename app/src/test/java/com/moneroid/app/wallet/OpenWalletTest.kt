package com.moneroid.app.wallet

import com.moneroid.wallet.ipc.IWalletService
import com.moneroid.wallet.ipc.WalletAccount
import com.moneroid.wallet.ipc.WalletContact
import com.moneroid.wallet.ipc.WalletSubaddress
import com.moneroid.wallet.ipc.WalletTx
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenWalletTest {
    /** A wallet process whose account n has [rows]`[n]` transactions and n + 1 addresses. */
    private fun service(vararg rows: Int) = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IWalletService::class.java)) { _, method, args ->
        when (method.name) {
            "accounts" -> Array(rows.size) { WalletAccount().apply { index = it } }
            "subaddresses" -> Array(args[0] as Int + 1) { WalletSubaddress().apply { index = it } }
            "contacts" -> arrayOf(WalletContact().apply { name = "Alice" })
            "walletHeight" -> 100L
            "history" -> {
                val start = args[1] as Int
                Array(minOf(args[2] as Int, rows[args[0] as Int] - start)) { WalletTx().apply { height = (start + it).toLong() } }
            }
            else -> error("unexpected call: ${method.name}")
        }
    } as IWalletService

    @Test fun readsEveryAccount() = runBlocking {
        val entry = WalletEntry("a1", "My wallet")
        val w = service(IPC_PAGE_ROWS + 3, 0).readWallet(entry)
        assertEquals(entry, w.entry)
        assertEquals(listOf(0, 1), w.accounts.map { it.index })
        assertEquals((0L until IPC_PAGE_ROWS + 3).toList(), w.activity.getValue(0).history.rows.map { it.height })
        assertEquals(100L, w.activity.getValue(0).history.walletHeight)
        assertTrue(w.activity.getValue(1).history.rows.isEmpty())
        assertEquals(listOf(1, 2), w.activity.toSortedMap().values.map { it.subaddresses.size })
        assertEquals(listOf("Alice"), w.contacts.map { it.name })
    }

    @Test fun historyStopsAtItsLimit() {
        assertFalse(service(IPC_PAGE_ROWS).readHistory(0).truncated)
        val long = service(MAX_HISTORY_ROWS + 1).readHistory(0)
        assertEquals(MAX_HISTORY_ROWS, long.rows.size)
        assertTrue(long.truncated)
    }
}
