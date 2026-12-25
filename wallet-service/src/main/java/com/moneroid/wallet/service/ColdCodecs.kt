package com.moneroid.wallet.service

import com.moneroid.wallet.ipc.ColdResult
import com.moneroid.wallet.ipc.LoadedTx
import com.moneroid.wallet.ipc.MultisigStatus
import com.moneroid.wallet.ipc.MultisigTxSummary
import com.moneroid.wallet.ipc.UnsignedTxSummary
import com.moneroid.wallet.ipc.WalletCodes
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer

/** Decodes the offline-signing replies of wallet_jni.cpp; null (fail closed) if malformed. */
internal object ColdCodec {
    private const val MAX_ERROR = 4096
    private const val MAX_TXS = 1000
    private const val MAX_DESTINATIONS = 1000

    fun result(bytes: ByteArray): ColdResult? = decode(bytes) { b ->
        ColdResult().apply {
            status = b.int
            a = b.long
            this.b = b.long
            c = b.long
            val n = b.int
            require(n in 0..MAX_TXS)
            txids = Array(n) { text(b, 64) }
            error = text(b, MAX_ERROR)
        }
    }

    fun summary(bytes: ByteArray): UnsignedTxSummary? = decode(bytes) { b ->
        UnsignedTxSummary().apply {
            status = b.int
            txCount = b.int
            amountIn = b.long
            fee = b.long
            change = b.long
            minRing = b.int
            dummyOutputs = b.int
            outputsToImport = b.long
            val n = b.int
            require(n in 0..MAX_DESTINATIONS)
            val addresses = Array(n) { "" }
            val amounts = LongArray(n)
            for (i in 0 until n) {
                addresses[i] = text(b, WalletCodes.MAX_ADDRESS_CHARS)
                amounts[i] = b.long
            }
            destinationAddresses = addresses
            destinationAmounts = amounts
            changeAddress = text(b, WalletCodes.MAX_ADDRESS_CHARS)
            paymentId = text(b, 16)
            error = text(b, MAX_ERROR)
            require(status != WalletCodes.OK || txCount > 0)
        }
    }

    fun loaded(bytes: ByteArray): LoadedTx? = decode(bytes) { b ->
        LoadedTx().apply {
            status = b.int
            error = text(b, MAX_ERROR)
            val n = b.int
            require(n in 0..bytes.size)
            val inner = ByteArray(n).also { b.get(it) }
            val p = requireNotNull(ProposalCodec.decode(inner))
            require(p.status == status)
            proposal = if (status == WalletCodes.OK) p else null
        }
    }

    fun failed(status: Int) = ColdResult().apply { this.status = status; txids = emptyArray(); error = "" }

    fun failedSummary(status: Int) = UnsignedTxSummary().apply {
        this.status = status
        destinationAddresses = emptyArray()
        destinationAmounts = LongArray(0)
        changeAddress = ""
        paymentId = ""
        error = ""
    }

    fun failedLoad(status: Int) = LoadedTx().apply { this.status = status; error = ""; proposal = null }

    private inline fun <T> decode(bytes: ByteArray, block: (ByteBuffer) -> T): T? = try {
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
        val a = ByteArray(len).also { b.get(it) }
        return String(a, Charsets.UTF_8)
    }
}

/** Decodes the multisig replies of wallet_jni.cpp; null (fail closed) if malformed. */
internal object MultisigCodec {
    fun status(bytes: ByteArray): MultisigStatus? = decode(bytes) { b ->
        MultisigStatus().apply {
            status = b.int
            enabled = flag(b)
            multisig = flag(b)
            ready = flag(b)
            canSetup = flag(b)
            partialKeyImages = flag(b)
            setupMessageKept = flag(b)
            threshold = b.int
            total = b.int
            roundsPassed = b.int
            roundsRequired = b.int
            require(threshold in 0..MAX_SIGNERS && total in 0..MAX_SIGNERS && threshold <= total)
            require(roundsPassed >= 0 && roundsRequired >= 0)
        }
    }

    fun txSummary(bytes: ByteArray): MultisigTxSummary? = decode(bytes) { b ->
        MultisigTxSummary().apply {
            status = b.int
            signers = b.int
            threshold = b.int
            signedByMe = flag(b)
            require(signers in 0..MAX_SIGNERS && threshold in 0..MAX_SIGNERS)
            val n = b.int
            require(n in 0..b.remaining())
            val inner = ByteArray(n).also { b.get(it) }
            summary = requireNotNull(ColdCodec.summary(inner))
            require(summary.status == status)
        }
    }

    fun failedStatus(status: Int) = MultisigStatus().apply { this.status = status }

    fun failedTx(status: Int) = MultisigTxSummary().apply { this.status = status; summary = ColdCodec.failedSummary(status) }

    /** The list multisigRound and importMultisigInfo take: u32 n + n * (u32 length + bytes). */
    fun list(items: List<ByteArray>): ByteArray {
        val b = ByteBuffer.allocate(4 + items.sumOf { 4 + it.size })
        b.putInt(items.size)
        items.forEach { b.putInt(it.size); b.put(it) }
        return b.array()
    }

    private const val MAX_SIGNERS = 16

    private fun flag(b: ByteBuffer): Boolean = when (b.get().toInt()) {
        0 -> false
        1 -> true
        else -> throw IllegalArgumentException("flag")
    }

    private inline fun <T> decode(bytes: ByteArray, block: (ByteBuffer) -> T): T? = try {
        val b = ByteBuffer.wrap(bytes)
        val out = block(b)
        require(!b.hasRemaining())
        out
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: BufferUnderflowException) {
        null
    }
}
