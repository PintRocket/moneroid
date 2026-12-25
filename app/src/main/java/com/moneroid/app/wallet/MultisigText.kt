package com.moneroid.app.wallet

import java.nio.ByteBuffer

/**
 * What the user pastes or scans for the key exchange, and the list format the wallet
 * process reads (u32 n + n * (u32 length + bytes), big-endian; wallet_jni.cpp parseList).
 */
object MultisigText {
    /** wallet2's key-exchange messages start with this (multisig_kex_msg.cpp, version 2). */
    const val KEX_PREFIX = "MultisigxV2"

    /** Copy/paste and QR may add line breaks or spaces; base58 has none. */
    fun clean(message: String): String = message.filterNot { it.isWhitespace() }

    fun looksLikeKexMessage(message: String): Boolean {
        val m = clean(message)
        return m.startsWith(KEX_PREFIX) && m.length > KEX_PREFIX.length + 32
    }

    fun encode(messages: List<String>): ByteArray = list(messages.map { clean(it).toByteArray(Charsets.US_ASCII) })

    fun list(items: List<ByteArray>): ByteArray {
        val b = ByteBuffer.allocate(4 + items.sumOf { 4 + it.size })
        b.putInt(items.size)
        items.forEach { b.putInt(it.size); b.put(it) }
        return b.array()
    }

    /**
     * multisigKexMessage's reply: this round's message, a newline, the previous round's.
     * Either may be empty (null here).
     */
    fun splitKexReply(text: String): Pair<String?, String?> {
        val cut = text.indexOf('\n')
        val now = if (cut < 0) text else text.substring(0, cut)
        val before = if (cut < 0) "" else text.substring(cut + 1)
        return now.ifEmpty { null } to before.ifEmpty { null }
    }
}
