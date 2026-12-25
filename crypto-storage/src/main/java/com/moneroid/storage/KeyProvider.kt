package com.moneroid.storage

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** The wrapping keys. Android Keystore in the app; an in-memory fake in JVM tests. */
public interface KeyProvider {
    /** Creates a new AES-256-GCM key under [alias], replacing any key there. */
    public fun create(alias: String): SecretKey
    public fun get(alias: String): SecretKey?
    public fun delete(alias: String)
    public fun aliases(): List<String>
}

/**
 * Non-exportable AES-256 keys in the Android Keystore. StrongBox when the device has one,
 * else the TEE. No user authentication (no biometrics, no device-lock dependence);
 * the build policy bans the authentication-binding setters.
 */
public class AndroidKeystoreKeys : KeyProvider {
    private val ks: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    /** Whether the last key created was StrongBox-backed. Null before any key is created. */
    @Volatile public var strongBox: Boolean? = null
        private set

    override fun create(alias: String): SecretKey {
        try {
            return generate(alias, strongBox = true).also { strongBox = true }
        } catch (_: StrongBoxUnavailableException) {
            // No StrongBox on this device: the TEE-backed Keystore is the fallback.
        }
        return generate(alias, strongBox = false).also { strongBox = false }
    }

    private fun generate(alias: String, strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .setIsStrongBoxBacked(strongBox)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }

    override fun get(alias: String): SecretKey? =
        try {
            ks.getKey(alias, null) as? SecretKey
        } catch (_: Exception) {
            null // fail closed
        }

    override fun delete(alias: String) {
        if (ks.containsAlias(alias)) ks.deleteEntry(alias)
    }

    override fun aliases(): List<String> = ks.aliases().toList()

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
