package com.moneroid.storage

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Device-bound storage for everything except non-sensitive UI preferences (project rule,
 * docs/ARCHITECTURE.md §Storage rule): wallet files, the wallet list, attempt counters
 * and the node list. Design: docs/ARCHITECTURE.md §Keys at rest.
 *
 *  - One layer: AES-256-GCM, in blocks of 1 MiB, under a random
 *    per-write data key, which is wrapped by a non-exportable Keystore key (StrongBox when
 *    present, else TEE), setUserAuthenticationRequired(false). Copied files can't be
 *    decrypted off-device. Wallet files inside are standard wallet2 files, already
 *    encrypted by wallet2 with the wallet's own password.
 *  - Integrity: GCM authenticates every file. The name and format version are associated
 *    data, so ciphertexts can't be swapped between names.
 *  - Rollback: a new Keystore key on every write; the old key is deleted after the new
 *    file is in place, so an older copy can't be decrypted any more. Leftover keys from
 *    an interrupted write are deleted on startup ([cleanUp]). The window between the
 *    write and the delete is an accepted risk.
 *  - Fail closed: [read] returns null only if there is no such file. One that is there but
 *    can't be decrypted (missing key, failed tag, Keystore failure) is a
 *    [SecretUnreadableException], so callers never overwrite it as if it were empty.
 *
 * Every call may throw IOException.
 *
 * Names: 1–64 chars of [a-z0-9._-], not starting with a dot.
 */
public interface SecretStore {
    /**
     * Runs [block] with the contents; null if there is no file [name]. The contents are decrypted
     * as they are read, so a damaged file may throw only after [block] has read part of it.
     */
    public suspend fun <T> read(name: String, block: suspend (InputStream) -> T): T?

    /**
     * Replaces the file with what [block] writes. If [block] throws, the old file stays.
     * Neither block may call the store.
     */
    public suspend fun write(name: String, block: suspend (OutputStream) -> Unit)
    public suspend fun delete(name: String)
    public suspend fun exists(name: String): Boolean

    /** For small files. Null if there is no file [name]. */
    public suspend fun read(name: String): ByteArray? = read(name) { it.readBytes() }
    public suspend fun write(name: String, plaintext: ByteArray): Unit = write(name) { it.write(plaintext) }
}

/** The file exists but could not be read or decrypted. It is left as it is. */
public class SecretUnreadableException(name: String, cause: Throwable? = null) : IOException("unreadable: $name", cause)
