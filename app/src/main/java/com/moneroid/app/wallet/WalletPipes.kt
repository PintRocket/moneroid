package com.moneroid.app.wallet

import android.os.ParcelFileDescriptor
import com.moneroid.wallet.ipc.WalletCodes
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

// Moving file bytes to and from the wallet process through pipes, off the Binder buffer.

/**
 * Streams [open]'s bytes into a pipe for the wallet process while [call] runs. Stops
 * writing past MAX_SIGNED_DATA_BYTES; the wallet process then answers TOO_LARGE.
 */
internal fun <T> withPipe(open: () -> InputStream, call: (ParcelFileDescriptor) -> T): T {
    val (r, w) = ParcelFileDescriptor.createPipe()
    val writer = Thread {
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(w).use { out ->
                open().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (total > WalletCodes.MAX_SIGNED_DATA_BYTES) break
                    }
                    buf.fill(0)
                }
            }
        } catch (_: Exception) {
            // Reader gone, or the file could not be read: the status code says what happened.
            runCatching { w.close() }
        }
    }
    writer.start()
    return try {
        call(r)
    } finally {
        r.close()
        writer.join()
    }
}

/**
 * Runs [call] with the write end of a pipe while a thread copies the read end into
 * [sink]. The second value is true only if everything reached the sink (at most
 * MAX_COLD_FILE_BYTES).
 */
internal fun <T> withSink(sink: () -> OutputStream, call: (ParcelFileDescriptor) -> T): Pair<T, Boolean> {
    val (r, w) = ParcelFileDescriptor.createPipe()
    val complete = java.util.concurrent.atomic.AtomicBoolean(false)
    val reader = Thread {
        try {
            ParcelFileDescriptor.AutoCloseInputStream(r).use { input ->
                sink().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > WalletCodes.MAX_COLD_FILE_BYTES) throw java.io.IOException("too large")
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
            complete.set(true)
        } catch (_: Exception) {
            runCatching { r.close() }
        }
    }
    reader.start()
    val result = try {
        call(w)
    } finally {
        w.close()
    }
    reader.join()
    return result to complete.get()
}

/**
 * Opens a wallet from its two wallet2 files. [keys] is zeroed. Throws what reading [cache]
 * throws; no wallet is open then. Call with the session's lock held.
 */
internal suspend fun WalletSession.openWithPipes(pw: ByteArray, keys: ByteArray, cache: InputStream?): Int = coroutineScope {
    val (kr, kw) = ParcelFileDescriptor.createPipe()
    val cachePipe = cache?.let { ParcelFileDescriptor.createPipe() }
    val writers = listOfNotNull(
        async(Dispatchers.IO) { copyToPipe(keys.inputStream(), kw).also { keys.fill(0) } },
        cachePipe?.let { (_, cw) -> async(Dispatchers.IO) { copyToPipe(cache, cw) } },
    )
    val status = try {
        withContext(Dispatchers.IO) { svc().openWallet(pw, kr, cachePipe?.get(0)) }
    } finally {
        // Binder sent copies; closing ours lets a writer fail fast if the reader is gone.
        kr.close()
        cachePipe?.get(0)?.close()
    }
    val unread = writers.awaitAll().firstNotNullOfOrNull { it }
    if (unread != null) {
        if (status == WalletCodes.OK) withContext(Dispatchers.IO) { svc().closeWallet() }
        throw unread
    }
    status
}

/** Copies [input] into the pipe and closes the pipe. Returns the failure if [input] could not be read. */
private fun copyToPipe(input: InputStream, pipe: ParcelFileDescriptor): Exception? {
    ParcelFileDescriptor.AutoCloseOutputStream(pipe).use { out ->
        val buf = ByteArray(PIPE_BUFFER)
        while (true) {
            val n = try {
                input.read(buf)
            } catch (e: Exception) { // damaged file, or a document that is gone
                return e
            }
            if (n < 0) return null
            try {
                out.write(buf, 0, n)
            } catch (_: IOException) {
                return null // the reader closed early (invalid data, process died): the status code says why
            }
        }
    }
}

/**
 * Saves the open wallet as [entry]. The wallet process's data goes straight into the encrypted
 * file, which replaces the old one only if everything arrived. Call with the session's lock held.
 */
internal suspend fun WalletSession.saveLocked(entry: WalletEntry): Int = coroutineScope {
    val (r, w) = ParcelFileDescriptor.createPipe()
    val status = async(Dispatchers.IO) { w.use { svc().saveWallet(it) } }
    try {
        files.writeWallet(entry.id) { out ->
            ParcelFileDescriptor.AutoCloseInputStream(r).use { copyUpTo(it, out, WalletStore.MAX_KEYS + WalletStore.MAX_CACHE) }
            val st = status.await()
            if (st != WalletCodes.OK) throw WalletError(st)
        }
        WalletCodes.OK
    } catch (e: WalletError) {
        e.code
    } catch (_: IOException) { // storage full, Keystore failure: the last save stays
        WalletCodes.IO_ERROR
    } finally {
        r.close() // ends a save that still writes
    }
}

/** Throws if [input] has more than [max] bytes. */
internal fun copyUpTo(input: InputStream, out: OutputStream, max: Int) {
    val buf = ByteArray(PIPE_BUFFER)
    var total = 0L
    while (true) {
        val n = input.read(buf)
        if (n < 0) return
        total += n
        if (total > max) throw IOException("too large")
        out.write(buf, 0, n)
    }
}

private const val PIPE_BUFFER = 64 * 1024
