package com.moneroid.wallet.service

import com.moneroid.wallet.ipc.ProofCheck
import com.moneroid.wallet.ipc.SecretResult
import com.moneroid.wallet.ipc.WalletCodes
import com.moneroid.wallet.ipc.WalletDetails
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer

/** Decodes the proof and secret replies of wallet_jni.cpp; null (fail closed) if malformed. */
internal object ProofCodec {
    private const val MAX_TEXT = 1024 * 1024
    private const val MAX_ERROR = 4096

    /** The reply buffer is zeroed once decoded; text is only kept for OK. */
    fun secret(bytes: ByteArray): SecretResult? = try {
        decode(bytes) { b ->
            SecretResult().apply {
                status = b.int
                val n = b.int
                require(n in 0..MAX_TEXT)
                val t = ByteArray(n).also { b.get(it) }
                text = if (status == WalletCodes.OK) t else null.also { t.fill(0) }
                error = text(b, MAX_ERROR)
            }
        }
    } finally {
        bytes.fill(0)
    }

    fun check(bytes: ByteArray): ProofCheck? = decode(bytes) { b ->
        ProofCheck().apply {
            status = b.int
            good = flag(b)
            received = b.long
            inPool = flag(b)
            confirmations = b.long
            total = b.long
            spent = b.long
            signatureType = b.int
            require(signatureType in 0..2)
            oldSignature = flag(b)
            error = text(b, MAX_ERROR)
        }
    }

    /** Null also when status is not OK. */
    fun details(bytes: ByteArray): WalletDetails? = decode(bytes) { b ->
        val status = b.int
        WalletDetails().apply {
            watchOnly = flag(b)
            deterministic = flag(b)
            restoreHeight = b.long
            primaryAddress = text(b, WalletCodes.MAX_ADDRESS_CHARS)
            missingKeyImages = flag(b)
        }.takeIf { status == WalletCodes.OK }
    }

    fun failedSecret(status: Int) = SecretResult().apply { this.status = status; text = null; error = "" }
    fun failedCheck(status: Int) = ProofCheck().apply { this.status = status; error = "" }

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

    private fun flag(b: ByteBuffer): Boolean = when (b.get().toInt()) {
        0 -> false
        1 -> true
        else -> throw IllegalArgumentException("flag")
    }

    private fun text(b: ByteBuffer, max: Int): String {
        val len = b.int
        require(len in 0..max)
        return String(ByteArray(len).also { b.get(it) }, Charsets.UTF_8)
    }
}
