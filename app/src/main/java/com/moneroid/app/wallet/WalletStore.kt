package com.moneroid.app.wallet

import com.moneroid.storage.SecretStore
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom

/**
 * Where wallets live in the Keystore-wrapped [SecretStore]: the wallet list, each wallet's two
 * wallet2 files and its wrong-password counter. Names are random ids, never what the user typed.
 *
 * The two wallet2 files are one stored file, "u32 keys length | keys | cache", so a save replaces
 * both or neither: wallet2 can't open keys and cache written under different passwords.
 */
internal class WalletStore(private val store: SecretStore) {
    private val random = SecureRandom()

    /** Wrong passwords for one wallet: "failures,notBefore(elapsedRealtime ms),bootCount". */
    data class Attempts(val failures: Int, val notBefore: Long, val boot: Int)

    fun newId(): String = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    /** One "id<TAB>name" line per wallet, UTF-8. Throws if the list is there but unreadable. */
    suspend fun list(): List<WalletEntry> {
        val b = store.read(LIST) ?: return emptyList()
        return String(b, Charsets.UTF_8).lineSequence().mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else WalletEntry(line.substring(0, tab), line.substring(tab + 1))
        }.filter { ID.matches(it.id) }.toList()
    }

    suspend fun writeList(list: List<WalletEntry>) =
        store.write(LIST, list.joinToString("\n") { "${it.id}\t${it.name}" }.toByteArray(Charsets.UTF_8))

    /** The wallet whose password screen the next launch shows; null after Exit or if it is gone. */
    suspend fun selected(list: List<WalletEntry>): String? {
        val id = readOrNull(SELECTED)?.toString(Charsets.US_ASCII) ?: return null
        return id.takeIf { list.any { w -> w.id == it } }
    }

    suspend fun select(id: String) = store.write(SELECTED, id.toByteArray(Charsets.US_ASCII))

    suspend fun clearSelected() = store.delete(SELECTED)

    /** Runs [block] with the wallet's keys and its cache, which may be empty. Null if the wallet has no files. */
    suspend fun <T> readWallet(id: String, block: suspend (keys: ByteArray, cache: InputStream) -> T): T? {
        if (!store.exists(walletName(id))) { // stored as two files by earlier builds
            val keys = store.read(keysName(id)) ?: return null
            return if (store.exists(cacheName(id))) store.read(cacheName(id)) { block(keys, it) }
            else block(keys, ByteArray(0).inputStream())
        }
        return store.read(walletName(id)) { stored ->
            val data = DataInputStream(stored)
            val n = data.readInt()
            if (n !in 1..MAX_KEYS) throw IOException("keys length")
            block(ByteArray(n).also(data::readFully), stored)
        }
    }

    /** Replaces both files with what [block] writes, in the stored layout. If it throws, they stay. */
    suspend fun writeWallet(id: String, block: suspend (OutputStream) -> Unit) {
        store.write(walletName(id), block)
        store.delete(keysName(id))
        store.delete(cacheName(id))
    }

    /** The wallet's files and counter; the list is the caller's. */
    suspend fun delete(id: String) {
        store.delete(walletName(id))
        store.delete(keysName(id))
        store.delete(cacheName(id))
        store.delete(attemptsName(id))
    }

    suspend fun readAttempts(id: String): Attempts? {
        val p = readOrNull(attemptsName(id))?.toString(Charsets.US_ASCII)?.split(',') ?: return null
        if (p.size != 3) return null
        val f = p[0].toIntOrNull() ?: return null
        val n = p[1].toLongOrNull() ?: return null
        val b = p[2].toIntOrNull() ?: return null
        return Attempts(f.coerceAtLeast(0), n, b)
    }

    suspend fun writeAttempts(id: String, a: Attempts) =
        store.write(attemptsName(id), "${a.failures},${a.notBefore},${a.boot}".toByteArray(Charsets.US_ASCII))

    /** For data with a safe default: unreadable counts as missing. */
    private suspend fun readOrNull(name: String): ByteArray? =
        try {
            store.read(name)
        } catch (_: IOException) {
            null
        }

    companion object {
        const val MAX_KEYS = 1024 * 1024
        const val MAX_CACHE = 256 * 1024 * 1024

        private const val LIST = "wallets"
        private const val SELECTED = "selected-wallet"
        private val ID = Regex("[0-9a-f]{16}")

        private fun walletName(id: String) = "w-$id"
        private fun keysName(id: String) = "w-$id.keys"
        private fun cacheName(id: String) = "w-$id.cache"
        private fun attemptsName(id: String) = "attempts-$id"
    }
}
