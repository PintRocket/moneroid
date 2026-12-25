package com.moneroid.storage

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory stand-in for the Android Keystore: plain JCA AES keys. */
private class FakeKeys : KeyProvider {
    val map = LinkedHashMap<String, SecretKey>()
    override fun create(alias: String): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { map[alias] = it }
    override fun get(alias: String): SecretKey? = map[alias]
    var failDelete = false
    override fun delete(alias: String) {
        if (failDelete) throw ProviderException("keystore")
        map.remove(alias)
    }
    override fun aliases(): List<String> = map.keys.toList()
}

class KeystoreFileStoreTest {
    private val dir: File = Files.createTempDirectory("store").toFile()
    private val keys = FakeKeys()
    private val store = KeystoreFileStore(dir, keys)

    private suspend fun assertUnreadable(name: String) =
        assertTrue(runCatching { store.read(name) }.exceptionOrNull() is SecretUnreadableException)

    @Test fun roundTripAndOneKeyPerFile() = runBlocking {
        val data = ByteArray(100_000) { it.toByte() }
        store.write("w-1.keys", data)
        assertArrayEquals(data, store.read("w-1.keys"))
        store.write("w-1.keys", byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), store.read("w-1.keys"))
        assertEquals(listOf("moneroid.store.w-1.keys.2"), keys.aliases())
        assertNull(store.read("missing"))
    }

    @Test fun tamperedFileFailsClosed() = runBlocking {
        store.write("a", "secret".toByteArray())
        val f = File(dir, "a")
        val b = f.readBytes()
        b[b.size - 3] = (b[b.size - 3].toInt() xor 1).toByte()
        f.writeBytes(b)
        assertUnreadable("a")
    }

    @Test fun fileCopiedUnderAnotherNameFailsClosed() = runBlocking {
        store.write("a", "one".toByteArray())
        store.write("b", "two".toByteArray())
        File(dir, "a").copyTo(File(dir, "b"), overwrite = true)
        assertUnreadable("b")
    }

    @Test fun olderCopyCannotBeRestored() = runBlocking {
        store.write("attempts-1", byteArrayOf(7))
        val old = File(dir, "attempts-1").readBytes()
        store.write("attempts-1", byteArrayOf(0))
        File(dir, "attempts-1").writeBytes(old)
        assertUnreadable("attempts-1")
    }

    @Test fun cleanUpRemovesLeftoversOfAnInterruptedWrite() = runBlocking {
        store.write("a", byteArrayOf(1))
        keys.create("moneroid.store.a.9") // key made, file never renamed
        File(dir, "a.tmp").writeBytes(byteArrayOf(0))
        keys.create("unrelated.key")
        store.cleanUp()
        assertEquals(listOf("moneroid.store.a.1", "unrelated.key"), keys.aliases().sorted())
        assertFalse(File(dir, "a.tmp").exists())
        assertArrayEquals(byteArrayOf(1), store.read("a"))
    }

    @Test fun missingKeyIsNotNoData() = runBlocking {
        store.write("a", byteArrayOf(1))
        keys.map.clear()
        assertUnreadable("a")
        assertNull(store.read("never-written"))
    }

    @Test fun cleanUpKeepsTheKeyOfAFileItCannotRead() = runBlocking {
        store.write("a", byteArrayOf(1))
        File(dir, "a").writeBytes(ByteArray(3))
        store.cleanUp()
        assertEquals(listOf("moneroid.store.a.1"), keys.aliases())
    }

    @Test fun keystoreFailureAfterAWriteKeepsTheNewFile() = runBlocking {
        store.write("a", byteArrayOf(1))
        keys.failDelete = true
        store.write("a", byteArrayOf(2))
        assertArrayEquals(byteArrayOf(2), store.read("a"))
        assertTrue(runCatching { store.delete("a") }.exceptionOrNull() is IOException)
    }

    @Test fun failedWriteKeepsTheOldFile() = runBlocking {
        store.write("a", byteArrayOf(1))
        File(dir, "a.tmp").mkdir() // the temporary file can't be created
        assertTrue(runCatching { store.write("a", byteArrayOf(2)) }.exceptionOrNull() is IOException)
        assertArrayEquals(byteArrayOf(1), store.read("a"))
        assertEquals(listOf("moneroid.store.a.1"), keys.aliases())
    }

    @Test fun deleteRemovesFileAndKey() = runBlocking {
        store.write("a", byteArrayOf(1))
        store.delete("a")
        assertFalse(store.exists("a"))
        assertTrue(keys.aliases().isEmpty())
    }

    @Test fun rejectsBadNames() {
        for (bad in listOf("", "../x", ".hidden", "A", "x.tmp", "a/b", "x".repeat(65))) {
            val r = runCatching { runBlocking { store.write(bad, byteArrayOf(1)) } }
            assertTrue("accepted '$bad'", r.isFailure)
        }
    }

    private val block = ChunkedGcm.CHUNK
    private val sealedBlock = block + ChunkedGcm.TAG_LEN
    private fun pattern(size: Int) = ByteArray(size) { (it * 31 + it / 4096).toByte() }

    @Test fun filesOfAnySizeAroundABlock() = runBlocking {
        for (size in listOf(0, 1, block - 1, block, block + 1, 3 * block)) {
            store.write("a", pattern(size))
            assertArrayEquals("size $size", pattern(size), store.read("a"))
        }
    }

    /** Swapped, missing or cut-off blocks, each block intact by itself. */
    @Test fun rearrangedBlocksFailClosed() = runBlocking {
        store.write("a", pattern(3 * block))
        val f = File(dir, "a")
        val good = f.readBytes()
        val start = good.size - 3 * sealedBlock
        fun part(i: Int) = good.copyOfRange(start + i * sealedBlock, start + (i + 1) * sealedBlock)
        val head = good.copyOfRange(0, start)
        for (bad in listOf(
            head + part(1) + part(0) + part(2),
            head + part(0) + part(2),
            head + part(0) + part(1),
            head + part(0) + part(1) + part(2) + part(2),
            good.copyOf(good.size - 1),
            head,
        )) {
            f.writeBytes(bad)
            assertUnreadable("a")
        }
        f.writeBytes(good)
        assertArrayEquals(pattern(3 * block), store.read("a"))
    }

    @Test fun abortedWriteKeepsTheOldFile() = runBlocking {
        store.write("a", byteArrayOf(1))
        val thrown = runCatching {
            store.write("a") { out ->
                out.write(pattern(2 * block))
                throw IllegalStateException("stop")
            }
        }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException && thrown.message == "stop") // not turned into an IOException
        assertArrayEquals(byteArrayOf(1), store.read("a"))
        assertEquals(listOf("moneroid.store.a.1"), keys.aliases())
        assertFalse(File(dir, "a.tmp").exists())
    }

    /** What a version 1 build stored: one IV and one tag for the whole file. */
    @Test fun readsVersionOneFilesAndReplacesThem() = runBlocking {
        val data = pattern(100_000)
        val head = "MNRD".toByteArray() + byteArrayOf(1) + ByteBuffer.allocate(8).putLong(5).array()
        val dek = ByteArray(32) { it.toByte() }
        fun seal(key: SecretKey, plain: ByteArray): Pair<ByteArray, ByteArray> {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key)
            c.updateAAD(head + "a".toByteArray())
            return Pair(c.iv, c.doFinal(plain))
        }
        val (wrapIv, wrapped) = seal(keys.create("moneroid.store.a.5"), dek)
        val (dataIv, sealed) = seal(SecretKeySpec(dek, "AES"), data)
        File(dir, "a").writeBytes(head + wrapIv + byteArrayOf(0, wrapped.size.toByte()) + wrapped + dataIv + sealed)

        store.cleanUp()
        assertArrayEquals(data, store.read("a"))
        store.write("a", data)
        assertArrayEquals(data, store.read("a"))
        assertEquals(listOf("moneroid.store.a.6"), keys.aliases())
    }
}
