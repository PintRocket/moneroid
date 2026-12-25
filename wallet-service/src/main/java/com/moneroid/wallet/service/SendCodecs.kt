package com.moneroid.wallet.service

import com.moneroid.wallet.ipc.PaymentRequest
import com.moneroid.wallet.ipc.ProposedTx
import com.moneroid.wallet.ipc.TxProposal
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletOutput
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer

/** wallet_jni.cpp nativeCreateTx request and reply. */
internal object ProposalCodec {
    private const val MAX_TXS = 1000

    /**
     * Null if the request is malformed (sizes, amounts, count, inputs). inputs: output public
     * keys (64 hex) for coin control; empty = wallet2 chooses.
     */
    fun request(addresses: Array<String>, amounts: LongArray, sweepAll: Boolean, max: Int, inputs: Array<String> = emptyArray()): ByteArray? {
        if (addresses.isEmpty() || addresses.size > max || addresses.size != amounts.size) return null
        if (sweepAll && addresses.size != 1) return null
        if (inputs.size > WalletCodes.MAX_INPUTS) return null
        val keys = inputs.map { OutputCodec.keyBytes(it) ?: return null }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(addresses.size)
            for (i in addresses.indices) {
                val a = addresses[i].toByteArray(Charsets.UTF_8)
                if (a.isEmpty() || a.size > WalletCodes.MAX_ADDRESS_CHARS || 0.toByte() in a) return null
                if (amounts[i] < 0 || (!sweepAll && amounts[i] == 0L)) return null
                writeInt(a.size); write(a); writeLong(amounts[i])
            }
            writeInt(keys.size)
            for (k in keys) { writeInt(k.size); write(k) }
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): TxProposal? = decodeOrNull(bytes) { b ->
        TxProposal().apply {
            status = b.int
            available = b.long
            needed = b.long
            val n = b.int
            require(n in 0..MAX_TXS)
            require(status == WalletCodes.OK || n == 0)
            txs = Array(n) {
                ProposedTx().apply {
                    txid = text(b, 64)
                    fee = b.long
                    weight = b.long
                    amount = b.long
                    val d = b.int
                    require(d in 1..64)
                    val addresses = Array(d) { "" }
                    val values = LongArray(d)
                    for (i in 0 until d) {
                        addresses[i] = text(b, WalletCodes.MAX_ADDRESS_CHARS)
                        values[i] = b.long
                    }
                    destinationAddresses = addresses
                    destinationAmounts = values
                }
            }
            require(status != WalletCodes.OK || txs.isNotEmpty())
        }
    }
}

/** wallet_jni.cpp nativeOutputs() (coin control, v15). */
internal object OutputCodec {
    private const val MAX_OUTPUTS = 1_000_000
    private const val KEY_BYTES = 32

    fun decode(bytes: ByteArray): Array<WalletOutput>? = decodeOrNull(bytes) { b ->
        val n = b.int
        require(n in 0..MAX_OUTPUTS)
        Array(n) {
            WalletOutput().apply {
                val key = ByteArray(b.int.also { require(it == KEY_BYTES) })
                b.get(key)
                publicKey = key.joinToString("") { "%02x".format(it) }
                txid = text(b, 64)
                amount = b.long
                height = b.long
                subaddress = b.int
                unlocked = flag(b)
                frozen = flag(b)
                require(amount >= 0 && height >= 0 && subaddress >= 0)
            }
        }
    }

    /** 64 hex characters to the 32-byte key; null otherwise. */
    fun keyBytes(hex: String): ByteArray? {
        if (hex.length != 2 * KEY_BYTES) return null
        return ByteArray(KEY_BYTES) { i ->
            val hi = Character.digit(hex[2 * i], 16)
            val lo = Character.digit(hex[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return null
            ((hi shl 4) or lo).toByte()
        }
    }
}

internal object UriCodec {
    fun decode(bytes: ByteArray): PaymentRequest? = decodeOrNull(bytes) { b ->
        PaymentRequest().apply {
            address = text(b, WalletCodes.MAX_ADDRESS_CHARS)
            paymentId = text(b, 64)
            amount = b.long
            description = text(b, WalletCodes.MAX_URI_CHARS)
            recipientName = text(b, WalletCodes.MAX_URI_CHARS)
            require(amount >= 0)
        }
    }
}

private inline fun <T> decodeOrNull(bytes: ByteArray, block: (ByteBuffer) -> T): T? = try {
    val b = ByteBuffer.wrap(bytes)
    val out = block(b)
    require(!b.hasRemaining())
    out
} catch (_: IllegalArgumentException) {
    null
} catch (_: BufferUnderflowException) {
    null
}

private fun text(b: ByteBuffer, max: Int): String {
    val len = b.int
    require(len in 0..max)
    val a = ByteArray(len)
    b.get(a)
    return String(a, Charsets.UTF_8)
}
