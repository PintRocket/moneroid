package com.moneroid.wallet.service

import com.moneroid.wallet.ipc.WalletAccount
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer

/** Decodes wallet_jni.cpp nativeAccounts(): see the format comment there. */
internal object AccountCodec {
    private const val MAX_ACCOUNTS = 100_000
    private const val MAX_FIELD = 4096

    fun decode(bytes: ByteArray): Array<WalletAccount>? = try {
        val b = ByteBuffer.wrap(bytes) // big-endian by default
        val n = b.int
        require(n in 0..MAX_ACCOUNTS)
        val out = Array(n) {
            WalletAccount().apply {
                index = b.int
                label = str(b)
                address = str(b)
                balance = b.long
                unlocked = b.long
            }
        }
        require(!b.hasRemaining())
        out
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: BufferUnderflowException) {
        null
    }

    private fun str(b: ByteBuffer): String {
        val len = b.int
        require(len in 0..MAX_FIELD)
        val a = ByteArray(len)
        b.get(a)
        return String(a, Charsets.UTF_8)
    }
}
