package com.itoolverse.sabsorted.backup.file

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KEYSTORE = "AndroidKeyStore"
private const val ALIAS = "backup_wrap"
private const val WRAPPING = "AES/GCM/NoPadding"
private const val TAG_BITS = 128

/**
 * Wraps with an Android Keystore key that needs no unlock prompt, so that a weekly backup can run alone.
 * Not proven: Android Keystore is not there in a unit test, so this has run on no phone or emulator yet.
 */
class KeystoreKeyWrapper : KeyWrapper {
    override fun wrap(bytes: ByteArray): ByteArray? =
        runCatching { encrypt(bytes, existing() ?: newKey()) }
            // A key that no longer works is replaced: only what is being written now is wrapped with it.
            .recoverCatching { encrypt(bytes, newKey()) }
            .getOrNull()

    /** Never makes a key: a missing one means what was wrapped is lost. */
    override fun unwrap(bytes: ByteArray): ByteArray? =
        runCatching {
            val ivSize = bytes[0].toInt()
            val cipher = Cipher.getInstance(WRAPPING)
            val parameters = GCMParameterSpec(TAG_BITS, bytes, 1, ivSize)
            cipher.init(Cipher.DECRYPT_MODE, checkNotNull(existing()), parameters)
            cipher.doFinal(bytes, 1 + ivSize, bytes.size - 1 - ivSize)
        }.getOrNull()

    private fun encrypt(
        bytes: ByteArray,
        key: SecretKey,
    ): ByteArray {
        val cipher = Cipher.getInstance(WRAPPING).apply { init(Cipher.ENCRYPT_MODE, key) }
        return byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + cipher.doFinal(bytes)
    }

    private fun existing(): SecretKey? =
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(ALIAS, null) as? SecretKey

    private fun newKey(): SecretKey {
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec =
            KeyGenParameterSpec
                .Builder(ALIAS, purposes)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply { init(spec) }.generateKey()
    }
}
