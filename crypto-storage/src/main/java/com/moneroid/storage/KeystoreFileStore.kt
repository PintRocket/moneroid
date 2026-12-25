package com.moneroid.storage

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [SecretStore] over files in [dir] (app-private storage).
 *
 * File format (version 2), all integers big-endian:
 * ```
 * "MNRD" | version u8 = 2 | generation u64
 * | wrap IV (12) | wrapped data key length u16 | wrapped data key (32 + 16 tag)
 * | nonce prefix (7) | blocks of up to 1 MiB, each followed by its 16-byte tag (ChunkedGcm)
 * ```
 * Version 1, still read: after the wrapped key come one data IV (12) and one ciphertext + tag.
 *
 * Associated data for every GCM operation: the header ("MNRD", version, generation) plus
 * the file name, so a file can't be renamed or have its generation edited.
 *
 * The data key is random per write and encrypted with the Keystore key
 * `moneroid.store.<name>.<generation>`. Only that key leaves the Keystore as a wrap/unwrap
 * operation, so large files (wallet caches) don't stream through StrongBox, which is slow.
 */
public class KeystoreFileStore(
    private val dir: File,
    private val keys: KeyProvider,
    private val random: SecureRandom = SecureRandom(),
) : SecretStore {
    private val mutex = Mutex()

    init {
        require(dir.isDirectory || dir.mkdirs()) { "storage directory" }
    }

    override suspend fun <T> read(name: String, block: suspend (InputStream) -> T): T? = io { readLocked(checkName(name), block) }

    override suspend fun write(name: String, block: suspend (OutputStream) -> Unit): Unit = io {
        val n = checkName(name)
        val old = header(File(dir, n))?.generation ?: maxGeneration(n)
        val gen = old + 1
        val alias = alias(n, gen)
        val tmp = File(dir, n + TMP)
        val dek = ByteArray(DEK_LEN).also(random::nextBytes)
        try {
            val head = headerBytes(gen)
            val ad = head + n.toByteArray(Charsets.UTF_8)
            val (wrapIv, wrapped) = wrap(alias, dek, ad)
            val prefix = ByteArray(ChunkedGcm.PREFIX_LEN).also(random::nextBytes)

            FileOutputStream(tmp).use { file ->
                DataOutputStream(file).apply {
                    write(head)
                    write(wrapIv)
                    writeShort(wrapped.size)
                    write(wrapped)
                    write(prefix)
                }
                ChunkedGcmOutputStream(file, SecretKeySpec(dek, "AES"), prefix, ad).use {
                    block(it)
                    it.finish()
                }
                file.fd.sync()
            }
            if (!tmp.renameTo(File(dir, n))) throw IOException("rename failed")
        } catch (e: Throwable) {
            tmp.delete()
            runCatching { keys.delete(alias) } // the old file and key stay valid; cleanUp() deletes a leftover
            throw e
        } finally {
            dek.fill(0)
        }
        // Older copies must stop working, but only once the rename itself is on disk: a power
        // cut could otherwise bring back the old file after its key is gone.
        // The write itself is done: a Keystore failure here leaves the old key to the next write.
        if (syncDirectory()) runCatching { deleteKeysExcept(n, keep = gen) }
    }

    override suspend fun delete(name: String): Unit = io {
        val n = checkName(name)
        File(dir, n).delete()
        File(dir, n + TMP).delete()
        deleteKeysExcept(n, keep = -1)
    }

    override suspend fun exists(name: String): Boolean = io { File(dir, checkName(name)).isFile }

    /**
     * Deletes leftovers of interrupted writes: temporary files, and keys that don't belong
     * to the current file of their name. Call once at startup, before other use.
     */
    public suspend fun cleanUp(): Unit = io {
        dir.listFiles()?.filter { it.name.endsWith(TMP) }?.forEach { it.delete() }
        for (alias in keys.aliases()) {
            if (!alias.startsWith(PREFIX)) continue
            val rest = alias.removePrefix(PREFIX)
            val dot = rest.lastIndexOf('.')
            val name = rest.substring(0, maxOf(dot, 0))
            val gen = rest.substring(dot + 1).toLongOrNull()
            val file = File(dir, name)
            val current = if (NAME.matches(name)) header(file)?.generation else null
            if (current == null && NAME.matches(name) && file.isFile) continue // unreadable now, maybe not later
            if (gen == null || gen != current) keys.delete(alias)
        }
    }

    /** Encrypts [dek] with a new Keystore key [alias]; returns the IV and the wrapped key. */
    private fun wrap(alias: String, dek: ByteArray, ad: ByteArray): Pair<ByteArray, ByteArray> =
        try {
            val wrap = Cipher.getInstance(GCM)
            wrap.init(Cipher.ENCRYPT_MODE, keys.create(alias)) // the Keystore picks the IV
            check(wrap.iv.size == IV_LEN)
            wrap.updateAAD(ad)
            Pair(wrap.iv, wrap.doFinal(dek))
        } catch (e: RuntimeException) { // some Keystore failures are not GeneralSecurityExceptions
            throw IOException("keystore", e)
        }

    private suspend fun <T> readLocked(n: String, block: suspend (InputStream) -> T): T? {
        val f = File(dir, n)
        if (!f.isFile) return null
        return unreadableAs(n) { f.inputStream() }.use { file ->
            unreadableAs(n) { decrypted(n, file) }.use { block(it) }
        }
    }

    /** The contents of [file], whose failures are [SecretUnreadableException]s. */
    private fun decrypted(n: String, file: FileInputStream): InputStream {
        val inp = DataInputStream(file)
        val head = ByteArray(HEADER_LEN).also(inp::readFully)
        val h = parseHeader(head) ?: throw SecretUnreadableException(n)
        val wrapKey = keys.get(alias(n, h.generation)) ?: throw SecretUnreadableException(n)
        val ad = head + n.toByteArray(Charsets.UTF_8)

        val wrapIv = ByteArray(IV_LEN).also(inp::readFully)
        val wrappedLen = inp.readUnsignedShort()
        if (wrappedLen != DEK_LEN + TAG_BITS / 8) throw SecretUnreadableException(n)
        val wrapped = ByteArray(wrappedLen).also(inp::readFully)
        val unwrap = Cipher.getInstance(GCM)
        unwrap.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(TAG_BITS, wrapIv))
        unwrap.updateAAD(ad)
        val dek = unwrap.doFinal(wrapped)
        val dataKey = SecretKeySpec(dek, "AES").also { dek.fill(0) } // keeps its own copy

        if (h.version == VERSION_ONE_TAG) {
            if (file.available() > MAX_ONE_TAG_FILE) throw SecretUnreadableException(n)
            val dataIv = ByteArray(IV_LEN).also(inp::readFully)
            val data = Cipher.getInstance(GCM)
            data.init(Cipher.DECRYPT_MODE, dataKey, GCMParameterSpec(TAG_BITS, dataIv))
            data.updateAAD(ad)
            return ByteArrayInputStream(data.doFinal(inp.readBytes()))
        }
        val prefix = ByteArray(ChunkedGcm.PREFIX_LEN).also(inp::readFully)
        val blocks = ChunkedGcmInputStream(file, file.channel.size() - file.channel.position(), dataKey, prefix, ad)
        return object : FilterInputStream(blocks) {
            override fun read(): Int = unreadableAs(n) { blocks.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = unreadableAs(n) { blocks.read(b, off, len) }
        }
    }

    /** Tampered, truncated, wrong key, Keystore failure. */
    private inline fun <T> unreadableAs(n: String, block: () -> T): T =
        try {
            block()
        } catch (e: Exception) {
            throw e as? SecretUnreadableException ?: SecretUnreadableException(n, e)
        }

    /** False if the file system refuses: the older key is then kept until the next write. */
    private fun syncDirectory(): Boolean =
        try {
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
            true
        } catch (_: IOException) {
            false
        }

    private fun deleteKeysExcept(n: String, keep: Long) {
        val p = "$PREFIX$n."
        for (a in keys.aliases()) {
            if (!a.startsWith(p)) continue
            val g = a.removePrefix(p).toLongOrNull() ?: continue
            if (g != keep) keys.delete(a)
        }
    }

    private fun maxGeneration(n: String): Long {
        val p = "$PREFIX$n."
        return keys.aliases().filter { it.startsWith(p) }
            .mapNotNull { it.removePrefix(p).toLongOrNull() }
            .maxOrNull() ?: 0
    }

    private class Header(val version: Byte, val generation: Long)

    private fun header(f: File): Header? =
        try {
            if (!f.isFile) null else f.inputStream().use { s ->
                val b = ByteArray(HEADER_LEN)
                if (s.readFully(b) != HEADER_LEN) null else parseHeader(b)
            }
        } catch (_: Exception) {
            null
        }

    private fun parseHeader(b: ByteArray): Header? {
        if (b.size != HEADER_LEN || !b.copyOfRange(0, 4).contentEquals(MAGIC) || (b[4] != VERSION && b[4] != VERSION_ONE_TAG)) return null
        var g = 0L
        for (i in 5 until 13) g = (g shl 8) or (b[i].toLong() and 0xff)
        return if (g > 0) Header(b[4], g) else null
    }

    private fun headerBytes(gen: Long): ByteArray {
        val b = ByteArray(HEADER_LEN)
        MAGIC.copyInto(b)
        b[4] = VERSION
        for (i in 0 until 8) b[12 - i] = (gen ushr (8 * i)).toByte()
        return b
    }

    private suspend fun <T> io(block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    block()
                } catch (e: GeneralSecurityException) {
                    throw IOException("keystore", e)
                } catch (e: ProviderException) { // what a failing Android Keystore throws
                    throw IOException("keystore", e)
                }
            }
        }

    private companion object {
        private const val GCM = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
        private const val IV_LEN = 12
        private const val DEK_LEN = 32
        private const val HEADER_LEN = 13
        private const val VERSION: Byte = 2
        private const val VERSION_ONE_TAG: Byte = 1
        private val MAGIC = "MNRD".toByteArray(Charsets.US_ASCII)
        private const val TMP = ".tmp"
        private const val PREFIX = "moneroid.store."

        /** A version 1 file is decrypted in memory. No build wrote larger ones. */
        private const val MAX_ONE_TAG_FILE = 66 * 1024 * 1024

        private val NAME = Regex("[a-z0-9_-][a-z0-9._-]{0,63}")

        private fun checkName(name: String): String {
            require(NAME.matches(name) && !name.endsWith(TMP)) { "invalid store name" }
            return name
        }

        private fun alias(n: String, gen: Long) = "$PREFIX$n.$gen"
    }
}
