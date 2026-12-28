// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val KEY_BYTES = 32
private const val SALT_BYTES = 16
private const val KEY_CHECK_TEXT = "ssbak-key-check"
private const val MAC = "HmacSHA256"

data class Argon2Settings(
    val memoryKib: Int,
    val iterations: Int,
    val lanes: Int,
) {
    companion object {
        /** The second recommended setting of RFC 9106. */
        val DEFAULT = Argon2Settings(memoryKib = 65_536, iterations = 3, lanes = 4)
    }
}

/** A derived key with what it was derived from. */
class BackupKey(
    val salt: ByteArray,
    val settings: Argon2Settings,
    val bytes: ByteArray,
) {
    override fun toString(): String = "BackupKey(hidden)"

    companion object {
        fun create(
            passphrase: String,
            settings: Argon2Settings = Argon2Settings.DEFAULT,
            salt: ByteArray = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) },
        ) = BackupKey(salt, settings, derive(passphrase, salt, settings))

        /** Argon2id, version 0x13, of the NFC form of [passphrase] as UTF-8. */
        fun derive(
            passphrase: String,
            salt: ByteArray,
            settings: Argon2Settings,
        ): ByteArray {
            val parameters =
                Argon2Parameters
                    .Builder(Argon2Parameters.ARGON2_id)
                    .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withMemoryAsKB(settings.memoryKib)
                    .withIterations(settings.iterations)
                    .withParallelism(settings.lanes)
                    .withSalt(salt)
                    .build()
            val password = Normalizer.normalize(passphrase, Normalizer.Form.NFC).toByteArray()
            val key = ByteArray(KEY_BYTES)
            Argon2BytesGenerator().apply { init(parameters) }.generateBytes(password, key)
            password.fill(0)
            return key
        }

        fun keyCheck(key: ByteArray): ByteArray =
            Mac.getInstance(MAC).apply { init(SecretKeySpec(key, MAC)) }.doFinal(KEY_CHECK_TEXT.toByteArray())
    }
}

/** The key, salt and settings as one block of bytes, before it is wrapped. */
internal fun keySet(key: BackupKey): ByteArray {
    val out = ByteArrayOutputStream()
    DataOutputStream(out).apply {
        writeInt(key.settings.memoryKib)
        writeInt(key.settings.iterations)
        writeByte(key.settings.lanes)
        writeByte(key.salt.size)
        write(key.salt)
        write(key.bytes)
    }
    return out.toByteArray()
}

internal fun readKeySet(bytes: ByteArray): BackupKey {
    val data = DataInputStream(ByteArrayInputStream(bytes))
    val settings = Argon2Settings(data.readInt(), data.readInt(), data.readUnsignedByte())
    val salt = ByteArray(data.readUnsignedByte()).also(data::readFully)
    return BackupKey(salt, settings, ByteArray(KEY_BYTES).also(data::readFully))
}

private const val KEYSTORE = "AndroidKeyStore"
private const val ALIAS = "lab_backup_wrap"
private const val WRAPPING = "AES/GCM/NoPadding"
private const val TAG_BITS = 128

/**
 * The stored key set, wrapped by an Android Keystore key that needs no unlock prompt, so that a
 * backup can run alone. The passphrase is never stored.
 */
class StoredKey(
    context: Context,
) {
    private val file = File(File(context.filesDir, "lab"), "backup.key")

    fun save(key: BackupKey) {
        val cipher = Cipher.getInstance(WRAPPING).apply { init(Cipher.ENCRYPT_MODE, wrappingKey()) }
        val wrapped = cipher.doFinal(keySet(key))
        val temporary = File(file.path + ".tmp")
        file.parentFile?.mkdirs()
        FileOutputStream(temporary).use {
            it.write(cipher.iv.size)
            it.write(cipher.iv)
            it.write(wrapped)
            it.fd.sync()
        }
        check(temporary.renameTo(file))
    }

    /** Null when there is none or it cannot be unwrapped: then the passphrase is needed again. */
    fun load(): BackupKey? =
        runCatching {
            val bytes = file.readBytes()
            val iv = bytes.copyOfRange(1, 1 + bytes[0])
            val cipher = Cipher.getInstance(WRAPPING)
            cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(TAG_BITS, iv))
            readKeySet(cipher.doFinal(bytes, 1 + iv.size, bytes.size - 1 - iv.size))
        }.getOrNull()

    private fun wrappingKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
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
