package com.moneroid.app.wallet

import com.moneroid.storage.SecretStore
import com.moneroid.storage.SecretUnreadableException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletStoreTest {
    private open class MemoryStore : SecretStore {
        val files = HashMap<String, ByteArray>()
        override suspend fun <T> read(name: String, block: suspend (InputStream) -> T): T? = files[name]?.let { block(it.inputStream()) }
        override suspend fun write(name: String, block: suspend (OutputStream) -> Unit) {
            files[name] = ByteArrayOutputStream().also { block(it) }.toByteArray()
        }
        override suspend fun delete(name: String) { files.remove(name) }
        override suspend fun exists(name: String) = name in files
    }

    private suspend fun WalletStore.readBoth(id: String) = readWallet(id) { keys, cache -> Pair(keys.toList(), cache.readBytes().toList()) }

    private val a = WalletEntry("0123456789abcdef", "A")
    private val b = WalletEntry("fedcba9876543210", "B")

    @Test fun keysAndCacheAreOneStoredFile() = runBlocking {
        val memory = MemoryStore()
        val store = WalletStore(memory)
        assertNull(store.readBoth(a.id))
        store.writeWallet(a.id) { it.write(byteArrayOf(0, 0, 0, 3, 1, 2, 3, 4, 5)) }
        assertEquals(setOf("w-${a.id}"), memory.files.keys)
        assertEquals(Pair(listOf<Byte>(1, 2, 3), listOf<Byte>(4, 5)), store.readBoth(a.id))
        store.delete(a.id)
        assertEquals(emptySet<String>(), memory.files.keys)
    }

    @Test fun readsWalletsStoredAsTwoFiles() = runBlocking {
        val memory = MemoryStore()
        memory.write("w-${a.id}.keys", byteArrayOf(1))
        memory.write("w-${a.id}.cache", byteArrayOf(2))
        val store = WalletStore(memory)
        assertEquals(Pair(listOf<Byte>(1), listOf<Byte>(2)), store.readBoth(a.id))
        store.writeWallet(a.id) { it.write(byteArrayOf(0, 0, 0, 1, 1, 2)) }
        assertEquals(setOf("w-${a.id}"), memory.files.keys)
        assertEquals(Pair(listOf<Byte>(1), listOf<Byte>(2)), store.readBoth(a.id))
    }

    @Test fun failedSaveKeepsBothFormats() = runBlocking {
        val memory = MemoryStore()
        memory.write("w-${a.id}.keys", byteArrayOf(1))
        val store = WalletStore(memory)
        assertTrue(runCatching { store.writeWallet(a.id) { throw IOException("full") } }.isFailure)
        assertEquals(Pair(listOf<Byte>(1), emptyList<Byte>()), store.readBoth(a.id))
    }

    @Test fun damagedLayoutIsRefused() = runBlocking {
        val store = WalletStore(MemoryStore())
        for (bad in listOf(byteArrayOf(0, 0), byteArrayOf(0, 0, 0, 0, 1), byteArrayOf(-1, 0, 0, 0, 1), byteArrayOf(0, 0, 0, 9, 1))) {
            store.writeWallet(a.id) { it.write(bad) }
            assertTrue(runCatching { store.readBoth(a.id) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun copyStopsAtTheCap() {
        val out = ByteArrayOutputStream()
        copyUpTo(ByteArray(100_000).inputStream(), out, 100_000)
        assertEquals(100_000, out.size())
        assertTrue(runCatching { copyUpTo(ByteArray(100_001).inputStream(), out, 100_000) }.exceptionOrNull() is IOException)
    }

    @Test fun unreadableListIsNotAnEmptyList() {
        val store = WalletStore(object : MemoryStore() {
            override suspend fun <T> read(name: String, block: suspend (InputStream) -> T): T? = throw SecretUnreadableException(name)
        })
        runBlocking {
            assertTrue(runCatching { store.list() }.exceptionOrNull() is SecretUnreadableException)
            assertNull(store.selected(listOf(a)))
            assertNull(store.readAttempts(a.id))
        }
    }

    @Test fun remembersSelectedWallet() = runBlocking {
        val store = WalletStore(MemoryStore())
        assertNull(store.selected(listOf(a, b)))
        store.select(a.id)
        store.select(b.id)
        assertEquals(b.id, store.selected(listOf(a, b)))
        store.clearSelected()
        assertNull(store.selected(listOf(a, b)))
    }

    @Test fun ignoresSelectedWalletThatIsGone() = runBlocking {
        val store = WalletStore(MemoryStore())
        store.select(b.id)
        assertNull(store.selected(listOf(a)))
    }
}
