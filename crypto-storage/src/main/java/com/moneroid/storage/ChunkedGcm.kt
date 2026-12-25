package com.moneroid.storage

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-GCM over a stream in blocks of [CHUNK] bytes, each with its own tag (the STREAM
 * construction). Android's AES-GCM keeps everything in memory until the tag, so one tag over a
 * whole wallet file would need several times its size in memory.
 *
 * Nonce of a block: prefix (7) | block number u32 | 1 for the last block, else 0. Blocks can't be
 * reordered, left out or cut off at the end. A key must be used for one stream only.
 */
internal object ChunkedGcm {
    const val CHUNK = 1024 * 1024
    const val PREFIX_LEN = 7
    const val TAG_LEN = 16

    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun cipher(): Cipher = Cipher.getInstance(TRANSFORMATION)

    fun init(cipher: Cipher, mode: Int, key: SecretKey, prefix: ByteArray, block: Int, last: Boolean, aad: ByteArray) {
        val nonce = ByteBuffer.allocate(PREFIX_LEN + 5).put(prefix).putInt(block).put(if (last) 1 else 0).array()
        cipher.init(mode, key, GCMParameterSpec(TAG_LEN * 8, nonce))
        cipher.updateAAD(aad)
    }
}

/** Encrypts into [out]. The stream is complete only after [finish]; [close] wipes the buffer. */
internal class ChunkedGcmOutputStream(
    private val out: OutputStream,
    private val key: SecretKey,
    private val prefix: ByteArray,
    private val aad: ByteArray,
) : OutputStream() {
    private val cipher = ChunkedGcm.cipher()
    private val plain = ByteArray(ChunkedGcm.CHUNK)
    private val sealed = ByteArray(ChunkedGcm.CHUNK + ChunkedGcm.TAG_LEN)
    private var filled = 0
    private var block = 0

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var from = off
        var left = len
        while (left > 0) {
            if (filled == plain.size) seal(last = false) // more follows, so this block isn't the last
            val n = minOf(left, plain.size - filled)
            b.copyInto(plain, filled, from, from + n)
            filled += n
            from += n
            left -= n
        }
    }

    fun finish() = seal(last = true)

    override fun close() = plain.fill(0)

    private fun seal(last: Boolean) {
        ChunkedGcm.init(cipher, Cipher.ENCRYPT_MODE, key, prefix, block++, last, aad)
        val n = cipher.doFinal(plain, 0, filled, sealed, 0)
        out.write(sealed, 0, n)
        filled = 0
    }
}

/**
 * Decrypts the [length] bytes that [input] still has. Every byte returned is authenticated; a
 * changed or shortened stream is an IOException by the end at the latest. [close] wipes the
 * buffer and leaves [input] open.
 */
internal class ChunkedGcmInputStream(
    private val input: InputStream,
    length: Long,
    private val key: SecretKey,
    private val prefix: ByteArray,
    private val aad: ByteArray,
) : InputStream() {
    private val cipher = ChunkedGcm.cipher()
    private val sealed = ByteArray(ChunkedGcm.CHUNK + ChunkedGcm.TAG_LEN)
    private val plain = ByteArray(ChunkedGcm.CHUNK)
    private var remaining = length
    private var position = 0
    private var available = 0
    private var block = 0
    private var done = false

    override fun read(): Int {
        val b = ByteArray(1)
        return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (position == available) {
            if (done) return -1
            open()
        }
        val n = minOf(len, available - position)
        plain.copyInto(b, off, position, position + n)
        position += n
        return n
    }

    override fun close() = plain.fill(0)

    private fun open() {
        val last = remaining <= sealed.size
        val n = if (last) remaining.toInt() else sealed.size
        if (input.readFully(sealed, n) != n) throw IOException("truncated")
        position = 0
        available = 0
        try {
            ChunkedGcm.init(cipher, Cipher.DECRYPT_MODE, key, prefix, block++, last, aad)
            available = cipher.doFinal(sealed, 0, n, plain, 0)
        } catch (e: GeneralSecurityException) {
            throw IOException("block ${block - 1}", e)
        }
        remaining -= n
        done = last
    }
}

/** Reads [n] bytes into [b], fewer only at the end. InputStream.readNBytes is API 33+; minSdk is 29. */
internal fun InputStream.readFully(b: ByteArray, n: Int = b.size): Int {
    var off = 0
    while (off < n) {
        val r = read(b, off, n - off)
        if (r < 0) break
        off += r
    }
    return off
}
