// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

internal const val MAGIC = "SSBAK"
internal const val FORMAT_VERSION = 1
internal const val MAX_HEADER = 4096
internal const val SEGMENT_BYTES = 1_048_576

private const val KDF_ARGON2ID = 1
private const val KDF_VERSION = 0x13
private const val CIPHER_TINK = 1
private const val COMPRESSION_GZIP = 1

private const val MAX_MEMORY_KIB = 131_072L
private const val MAX_ITERATIONS = 10L
private const val MAX_LANES = 8
private const val MIN_KIB_PER_LANE = 8
private const val MIN_SALT = 16
private const val MAX_SALT = 32

/** magic, format_version and header_length. */
private const val PREFIX_BYTES = 11

enum class BackupFailure { NOT_A_BACKUP, NEWER_VERSION, BAD_HEADER, OVER_LIMIT, WRONG_PASSPHRASE, DAMAGED }

/** Why a file was refused. It never quotes the file. */
class BackupException(
    val failure: BackupFailure,
) : IOException(failure.name)

internal fun refuse(failure: BackupFailure): Nothing = throw BackupException(failure)

/** AES-GCM-HKDF streaming with HKDF-SHA256, a 256-bit key, 1 MiB segments and no first segment offset. */
internal fun backupCipher(key: ByteArray) = AesGcmHkdfStreaming(key, "HmacSha256", KEY_BYTES, SEGMENT_BYTES, 0)

/** The readable part at the start of a file. All of its bytes are the associated data of the rest. */
class BackupHeader(
    val settings: Argon2Settings,
    val salt: ByteArray,
    val createdAt: Long,
    val appVersion: String,
    val keyCheck: ByteArray,
) {
    fun encode(): ByteArray {
        val version = appVersion.toByteArray()
        require(version.size <= UByte.MAX_VALUE.toInt())
        val fields = ByteArrayOutputStream()
        DataOutputStream(fields).apply {
            writeByte(KDF_ARGON2ID)
            writeByte(KDF_VERSION)
            writeInt(settings.memoryKib)
            writeInt(settings.iterations)
            writeByte(settings.lanes)
            writeByte(salt.size)
            write(salt)
            writeByte(CIPHER_TINK)
            writeByte(COMPRESSION_GZIP)
            writeLong(createdAt)
            writeByte(version.size)
            write(version)
            write(keyCheck)
        }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            write(MAGIC.toByteArray())
            writeShort(FORMAT_VERSION)
            writeInt(PREFIX_BYTES + fields.size())
            fields.writeTo(this)
        }
        return out.toByteArray()
    }

    companion object {
        /** The header and its bytes as read. Every limit is checked here, before any key is derived. */
        fun read(input: InputStream): Pair<BackupHeader, ByteArray> {
            val prefix = ByteArray(PREFIX_BYTES)
            readOr(input, prefix, 0, BackupFailure.NOT_A_BACKUP)
            val data = DataInputStream(prefix.inputStream())
            if (String(ByteArray(MAGIC.length).also(data::readFully)) != MAGIC) refuse(BackupFailure.NOT_A_BACKUP)
            val version = data.readUnsignedShort()
            if (version > FORMAT_VERSION) refuse(BackupFailure.NEWER_VERSION)
            if (version != FORMAT_VERSION) refuse(BackupFailure.BAD_HEADER)
            val length = data.readInt()
            if (length !in PREFIX_BYTES..MAX_HEADER) refuse(BackupFailure.BAD_HEADER)
            val bytes = prefix.copyOf(length)
            readOr(input, bytes, PREFIX_BYTES, BackupFailure.BAD_HEADER)
            return parse(bytes) to bytes
        }

        private fun readOr(
            input: InputStream,
            into: ByteArray,
            from: Int,
            failure: BackupFailure,
        ) {
            var at = from
            while (at < into.size) {
                val count = input.read(into, at, into.size - at)
                if (count < 0) refuse(failure)
                at += count
            }
        }

        private fun parse(bytes: ByteArray): BackupHeader {
            val data = DataInputStream(bytes.inputStream(PREFIX_BYTES, bytes.size - PREFIX_BYTES))
            return try {
                val settings = readSettings(data)
                val saltSize = data.readUnsignedByte()
                if (saltSize !in MIN_SALT..MAX_SALT) refuse(BackupFailure.BAD_HEADER)
                val salt = ByteArray(saltSize).also(data::readFully)
                if (data.readUnsignedByte() != CIPHER_TINK) refuse(BackupFailure.BAD_HEADER)
                if (data.readUnsignedByte() != COMPRESSION_GZIP) refuse(BackupFailure.BAD_HEADER)
                val createdAt = data.readLong()
                val appVersion = String(ByteArray(data.readUnsignedByte()).also(data::readFully))
                val keyCheck = ByteArray(KEY_BYTES).also(data::readFully)
                if (data.available() != 0) refuse(BackupFailure.BAD_HEADER)
                BackupHeader(settings, salt, createdAt, appVersion, keyCheck)
            } catch (ignored: EOFException) {
                // The fields run past header_length.
                refuse(BackupFailure.BAD_HEADER)
            }
        }

        private fun readSettings(data: DataInputStream): Argon2Settings {
            if (data.readUnsignedByte() != KDF_ARGON2ID) refuse(BackupFailure.BAD_HEADER)
            if (data.readUnsignedByte() != KDF_VERSION) refuse(BackupFailure.BAD_HEADER)
            val memory = data.readInt().toUInt().toLong()
            val iterations = data.readInt().toUInt().toLong()
            val lanes = data.readUnsignedByte()
            if (memory > MAX_MEMORY_KIB || iterations > MAX_ITERATIONS || lanes > MAX_LANES) {
                refuse(BackupFailure.OVER_LIMIT)
            }
            if (iterations < 1 || lanes < 1 || memory < MIN_KIB_PER_LANE * lanes) refuse(BackupFailure.BAD_HEADER)
            return Argon2Settings(memory.toInt(), iterations.toInt(), lanes)
        }
    }
}
