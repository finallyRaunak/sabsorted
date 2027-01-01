package com.itoolverse.sabsorted.backup.file

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

private const val MAGIC = "SSBAK"
private const val FORMAT_VERSION = 1
internal const val MAX_HEADER = 4096

/** magic, format_version and header_length. */
private const val PREFIX_BYTES = 11

/** How far after the header the hash reaches: Tink's own header, which differs in every file. */
internal const val HASHED_AFTER_HEADER = 40

private const val KDF_NONE = 0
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

/** The readable part at the start of a file. All of its bytes are the associated data of the rest. */
@Suppress("LongParameterList") // The fields of the header.
class BackupHeader internal constructor(
    /** Null without a passphrase. */
    val settings: Argon2Settings?,
    /** Without a passphrase these bytes are the key. */
    val salt: ByteArray,
    val createdAt: Long,
    val appVersion: String,
    val hint: String?,
    internal val keyCheck: ByteArray,
    internal val bytes: ByteArray,
    internal val after: ByteArray,
) {
    val protected: Boolean get() = settings != null

    /** SHA-256 of the header and the next 40 bytes. It tells this file from every other. */
    val hash: ByteArray get() = headerHash(bytes, after)
}

internal fun headerHash(
    header: ByteArray,
    after: ByteArray,
): ByteArray =
    MessageDigest.getInstance("SHA-256").run {
        update(header)
        digest(after)
    }

/** [settings] null means without a passphrase: then [salt] is [key] itself and there is no [hint]. */
@Suppress("LongParameterList") // The fields of the header.
internal fun encodeHeader(
    settings: Argon2Settings?,
    salt: ByteArray,
    createdAt: Long,
    appVersion: String,
    hint: String?,
    key: ByteArray,
): ByteArray {
    val version = appVersion.toByteArray()
    val hintBytes = hint.orEmpty().toByteArray()
    require(version.size <= UByte.MAX_VALUE.toInt() && salt.size in MIN_SALT..MAX_SALT)
    if (hintBytes.size > MAX_HINT_BYTES) refuse(FileProblem.OVER_LIMIT)
    val fields = ByteArrayOutputStream()
    DataOutputStream(fields).apply {
        writeByte(if (settings == null) KDF_NONE else KDF_ARGON2ID)
        writeByte(if (settings == null) 0 else KDF_VERSION)
        writeInt(settings?.memoryKib ?: 0)
        writeInt(settings?.iterations ?: 0)
        writeByte(settings?.lanes ?: 0)
        writeByte(salt.size)
        write(salt)
        writeByte(CIPHER_TINK)
        writeByte(COMPRESSION_GZIP)
        writeLong(createdAt)
        writeByte(version.size)
        write(version)
        writeShort(hintBytes.size)
        write(hintBytes)
        write(keyCheck(key))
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

/** Reads the header and the 40 bytes after it. Every limit is checked here, before any key is derived. */
internal fun readHeader(input: InputStream): BackupHeader {
    val prefix = ByteArray(PREFIX_BYTES)
    val count = input.fill(prefix)
    if (count < MAGIC.length || String(prefix, 0, MAGIC.length) != MAGIC) refuse(FileProblem.NOT_A_BACKUP)
    if (count < PREFIX_BYTES) refuse(FileProblem.DAMAGED)
    val numbers = ByteBuffer.wrap(prefix, MAGIC.length, PREFIX_BYTES - MAGIC.length)
    val version = numbers.short.toUShort().toInt()
    if (version > FORMAT_VERSION) refuse(FileProblem.NEWER_VERSION)
    if (version != FORMAT_VERSION) refuse(FileProblem.BAD_HEADER)
    val length = numbers.int
    if (length !in PREFIX_BYTES..MAX_HEADER) refuse(FileProblem.BAD_HEADER)
    val bytes = prefix.copyOf(length)
    if (input.fill(bytes, PREFIX_BYTES) < length) refuse(FileProblem.DAMAGED)
    val after = ByteArray(HASHED_AFTER_HEADER)
    val fields = DataInputStream(bytes.inputStream(PREFIX_BYTES, length - PREFIX_BYTES))
    val header =
        try {
            parse(fields, bytes, after)
        } catch (ignored: EOFException) {
            // The fields run past header_length.
            refuse(FileProblem.BAD_HEADER)
        } catch (ignored: CharacterCodingException) {
            refuse(FileProblem.BAD_HEADER)
        }
    if (fields.available() != 0) refuse(FileProblem.BAD_HEADER)
    if (input.fill(after) < after.size) refuse(FileProblem.DAMAGED)
    return header
}

private fun parse(
    data: DataInputStream,
    bytes: ByteArray,
    after: ByteArray,
): BackupHeader {
    val kdf = data.readUnsignedByte()
    val kdfVersion = data.readUnsignedByte()
    val memory = data.readInt().toUInt().toLong()
    val iterations = data.readInt().toUInt().toLong()
    val lanes = data.readUnsignedByte()
    val settings = settingsOf(kdf, kdfVersion, memory, iterations, lanes)
    val saltSize = data.readUnsignedByte()
    if (saltSize !in MIN_SALT..MAX_SALT || (settings == null && saltSize != KEY_BYTES)) refuse(FileProblem.BAD_HEADER)
    val salt = ByteArray(saltSize).also(data::readFully)
    if (data.readUnsignedByte() != CIPHER_TINK) refuse(FileProblem.BAD_HEADER)
    if (data.readUnsignedByte() != COMPRESSION_GZIP) refuse(FileProblem.BAD_HEADER)
    val createdAt = data.readLong()
    val appVersion = String(ByteArray(data.readUnsignedByte()).also(data::readFully))
    val hintSize = data.readUnsignedShort()
    if (hintSize > MAX_HINT_BYTES) refuse(FileProblem.OVER_LIMIT)
    if (settings == null && hintSize != 0) refuse(FileProblem.BAD_HEADER)
    val hint = ByteArray(hintSize).also(data::readFully).decodeToString(throwOnInvalidSequence = true)
    val check = ByteArray(KEY_BYTES).also(data::readFully)
    return BackupHeader(settings, salt, createdAt, appVersion, hint.ifEmpty { null }, check, bytes, after)
}

private fun settingsOf(
    kdf: Int,
    version: Int,
    memory: Long,
    iterations: Long,
    lanes: Int,
): Argon2Settings? {
    if (memory > MAX_MEMORY_KIB || iterations > MAX_ITERATIONS || lanes > MAX_LANES) refuse(FileProblem.OVER_LIMIT)
    val isNone = kdf == KDF_NONE && version == 0 && memory == 0L && iterations == 0L && lanes == 0
    val isArgon = kdf == KDF_ARGON2ID && version == KDF_VERSION && canRun(memory, iterations, lanes)
    if (!isNone && !isArgon) refuse(FileProblem.BAD_HEADER)
    return if (isArgon) Argon2Settings(memory.toInt(), iterations.toInt(), lanes) else null
}

private fun canRun(
    memory: Long,
    iterations: Long,
    lanes: Int,
) = iterations >= 1 && lanes >= 1 && memory >= MIN_KIB_PER_LANE * lanes
