package com.moneroid.wallet.service

import com.moneroid.wallet.ipc.WalletContact
import com.moneroid.wallet.ipc.WalletSubaddress
import com.moneroid.wallet.ipc.WalletTx
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer

/** Decodes wallet_jni.cpp nativeSubaddresses(): see the format comment there. */
internal object SubaddressCodec {
    private const val MAX_SUBADDRESSES = 1_000_000

    fun decode(bytes: ByteArray): Array<WalletSubaddress>? = parse(bytes) { b ->
        val n = b.int
        require(n in 0..MAX_SUBADDRESSES)
        Array(n) {
            WalletSubaddress().apply {
                index = b.int
                label = str(b, 4096)
                address = str(b, 4096)
                used = flag(b)
            }
        }
    }
}

/** Decodes wallet_jni.cpp nativeContacts(). Names from desktop wallets may exceed our own label limit. */
internal object ContactCodec {
    private const val MAX_CONTACTS = 100_000

    fun decode(bytes: ByteArray): Array<WalletContact>? = parse(bytes) { b ->
        val n = count(b, MAX_CONTACTS)
        Array(n) { i ->
            WalletContact().apply {
                index = i
                name = str(b, 4096)
                address = str(b, 4096)
            }
        }
    }
}

/** Decodes wallet_jni.cpp nativeHistory(), then merges and sorts the rows (see [History]). */
internal object HistoryCodec {
    private const val MAX_ROWS = 10_000_000
    private const val MAX_LIST = 1_000_000

    fun decode(bytes: ByteArray): Array<WalletTx>? = parse(bytes) { b ->
        b.long // wallet height: walletHeight() gives it on its own
        val n = b.int
        require(n in 0..MAX_ROWS)
        Array(n) {
            WalletTx().apply {
                txid = str(b, 64)
                val f = b.get().toInt()
                incoming = f and 1 != 0
                pending = f and 2 != 0
                failed = f and 4 != 0
                coinbase = f and 8 != 0
                unlocked = f and 16 != 0
                amount = b.long
                fee = b.long
                height = b.long
                timestamp = b.long
                unlockTime = b.long
                account = b.int
                subaddresses = IntArray(count(b, MAX_LIST)) { b.int }
                paymentId = str(b, 64)
                note = str(b, 4096)
                val d = count(b, MAX_LIST)
                val addresses = arrayOfNulls<String>(d)
                val amounts = LongArray(d)
                for (i in 0 until d) {
                    addresses[i] = str(b, 4096)
                    amounts[i] = b.long
                }
                @Suppress("UNCHECKED_CAST")
                destinationAddresses = addresses as Array<String>
                destinationAmounts = amounts
            }
        }
    }
}

/** History rows as the app sees them. */
internal object History {
    /**
     * One row per transaction and direction: wallet2 records an incoming transaction once
     * per receiving subaddress (payment_details), so those rows are merged. Newest first,
     * pending before mined.
     */
    fun mergeAndSort(rows: Array<WalletTx>): List<WalletTx> {
        val merged = LinkedHashMap<String, WalletTx>()
        for (r in rows) {
            val key = "${r.txid}/${r.incoming}/${r.pending}"
            val m = merged[key]
            if (m == null) {
                merged[key] = r
            } else {
                m.amount += r.amount
                m.subaddresses = (m.subaddresses + r.subaddresses).distinct().sorted().toIntArray()
                m.unlocked = m.unlocked && r.unlocked
            }
        }
        return merged.values.sortedWith(
            compareByDescending<WalletTx> { it.pending }
                .thenByDescending { it.height }
                .thenByDescending { it.timestamp }
                .thenBy { it.txid },
        )
    }
}

private inline fun <T> parse(bytes: ByteArray, block: (ByteBuffer) -> T): T? = try {
    val b = ByteBuffer.wrap(bytes) // big-endian by default
    val out = block(b)
    require(!b.hasRemaining())
    out
} catch (_: IllegalArgumentException) {
    null
} catch (_: BufferUnderflowException) {
    null
}

private fun count(b: ByteBuffer, max: Int): Int = b.int.also { require(it in 0..max) }

/** One byte, 0 or 1 (shared by the codecs in this package). */
internal fun flag(b: ByteBuffer): Boolean = when (b.get().toInt()) {
    0 -> false
    1 -> true
    else -> throw IllegalArgumentException("flag")
}

private fun str(b: ByteBuffer, max: Int): String {
    val len = b.int
    require(len in 0..max)
    val a = ByteArray(len)
    b.get(a)
    return String(a, Charsets.UTF_8)
}
