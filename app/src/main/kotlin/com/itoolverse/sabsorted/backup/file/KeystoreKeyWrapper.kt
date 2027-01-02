package com.itoolverse.sabsorted.backup.file

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KEYSTORE = "AndroidKeyStore"
private const val WRAPPING = "AES/GCM/NoPadding"
private const val TAG_BITS = 128

/**
 * Wraps with Android Keystore keys that need no unlock prompt, so that a weekly backup can run alone. Each owner
 * has its own [prefix].
 * Not proven: Android Keystore is not there in a unit test, so this has run on no phone or emulator yet.
 */
class KeystoreKeyWrapper(
    private val prefix: String = "backup_wrap",
) : KeyWrapper {
    override fun wrap(bytes: ByteArray): Wrapped? =
        runCatching {
            val alias = "$prefix.${UUID.randomUUID()}"
            val cipher = Cipher.getInstance(WRAPPING).apply { init(Cipher.ENCRYPT_MODE, newKey(alias)) }
            Wrapped(alias, byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + cipher.doFinal(bytes))
        }.getOrNull()

    /** Never makes a key: a missing one means what was wrapped is lost. */
    override fun unwrap(wrapped: Wrapped): ByteArray? =
        runCatching {
            val bytes = wrapped.bytes
            val ivSize = bytes[0].toInt()
            val cipher = Cipher.getInstance(WRAPPING)
            val parameters = GCMParameterSpec(TAG_BITS, bytes, 1, ivSize)
            val key = checkNotNull(store().getKey(wrapped.alias, null) as? SecretKey)
            cipher.init(Cipher.DECRYPT_MODE, key, parameters)
            cipher.doFinal(bytes, 1 + ivSize, bytes.size - 1 - ivSize)
        }.getOrNull()

    override fun aliases(): Set<String> =
        runCatching {
            store()
                .aliases()
                .toList()
                .filter { it.startsWith("$prefix.") }
                .toSet()
        }.getOrDefault(emptySet())

    override fun delete(alias: String) {
        runCatching { store().deleteEntry(alias) }
    }

    private fun store() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun newKey(alias: String): SecretKey {
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec =
            KeyGenParameterSpec
                .Builder(alias, purposes)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }
}
