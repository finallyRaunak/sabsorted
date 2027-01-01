// The numbers and the record encoding of "Backup file" in docs/data-model.md, shared by writer and reader, so that
// the app never makes a file it cannot read.

package com.itoolverse.sabsorted.backup.file

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal const val KEY_BYTES = 32
internal const val SEGMENT_BYTES = 1_048_576
internal const val MAX_RECORDS = 5_000_000
internal const val MAX_JSON_BYTES = 4_194_304
internal const val MAX_ATTACHMENT_BYTES = 33_554_432L
internal const val MAX_CONTENT_PARTS = 100
internal const val MAX_LEFT_OUT_PARTS = 1_000
internal const val CHUNK_BYTES = 65_536

/** n (4), part index (2) and chunk index (4). */
internal const val CHUNK_PREFIX = 10

private const val MAC = "HmacSHA256"
private const val KEY_CHECK_TEXT = "ssbak-key-check"

/** What a test makes smaller, so that it can try every place of a file. */
internal class FormatLimits(
    val segmentBytes: Int = SEGMENT_BYTES,
    val maxRecords: Int = MAX_RECORDS,
)

/** Something in a file is not as the format says. It says nothing else. */
internal class Broken : IOException()

internal fun broken(): Nothing = throw Broken()

internal fun refuse(problem: FileProblem): Nothing = throw BackupFileException(problem)

/** AES-GCM-HKDF streaming with HKDF-SHA256, a 256-bit key and no first segment offset. */
internal fun backupCipher(
    key: ByteArray,
    segmentBytes: Int,
) = AesGcmHkdfStreaming(key, "HmacSha256", KEY_BYTES, segmentBytes, 0)

internal fun keyCheck(key: ByteArray): ByteArray =
    Mac.getInstance(MAC).apply { init(SecretKeySpec(key, MAC)) }.doFinal(KEY_CHECK_TEXT.toByteArray())

/** Fills [into] from [from] on, as far as the stream goes. Returns how far that was. */
internal fun InputStream.fill(
    into: ByteArray,
    from: Int = 0,
): Int {
    var at = from
    while (at < into.size) {
        val count = read(into, at, into.size - at)
        if (count < 0) break
        at += count
    }
    return at
}

private val json =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

@Suppress("MagicNumber") // The numbers of the data model.
internal enum class RecordType(
    val code: Int,
) {
    MANIFEST(1),
    SMS(2),
    MMS(3),
    CHUNK(4),
    MESSAGE_NOTE(5),
    CHAT_NOTE(6),
    SENDER_NOTE(7),
    CORRECTION_NOTE(8),
    SPAM_NOTE(9),
    SETTINGS(10),
    END(11),
}

/** The type and payload of [record] as they stand in a file. */
internal fun encodeRecord(record: BackupRecord): Pair<Int, ByteArray> {
    val (type, text) =
        when (record) {
            is BackupRecord.Chunk -> return RecordType.CHUNK.code to chunkPayload(record)
            is BackupRecord.Manifest -> RecordType.MANIFEST to json.encodeToString(record)
            is BackupRecord.Sms -> RecordType.SMS to json.encodeToString(record)
            is BackupRecord.Mms -> RecordType.MMS to json.encodeToString(record)
            is BackupRecord.MessageNote -> RecordType.MESSAGE_NOTE to json.encodeToString(record)
            is BackupRecord.ChatNote -> RecordType.CHAT_NOTE to json.encodeToString(record)
            is BackupRecord.SenderNote -> RecordType.SENDER_NOTE to json.encodeToString(record)
            is BackupRecord.CorrectionNote -> RecordType.CORRECTION_NOTE to json.encodeToString(record)
            is BackupRecord.SpamNote -> RecordType.SPAM_NOTE to json.encodeToString(record)
            is BackupRecord.Settings -> RecordType.SETTINGS to json.encodeToString(record)
            is BackupRecord.End -> RecordType.END to json.encodeToString(record)
        }
    return type.code to escapeHalves(text).toByteArray()
}

/** Null for a type this version does not know. Throws when the payload is not what its type says. */
internal fun decodeRecord(
    type: Int,
    payload: ByteArray,
): BackupRecord? {
    val known = RecordType.entries.find { it.code == type } ?: return null
    val text by lazy { payload.decodeToString(throwOnInvalidSequence = true) }
    return when (known) {
        RecordType.MANIFEST -> json.decodeFromString<BackupRecord.Manifest>(text)
        RecordType.SMS -> json.decodeFromString<BackupRecord.Sms>(text)
        RecordType.MMS -> json.decodeFromString<BackupRecord.Mms>(text)
        RecordType.MESSAGE_NOTE -> json.decodeFromString<BackupRecord.MessageNote>(text)
        RecordType.CHAT_NOTE -> json.decodeFromString<BackupRecord.ChatNote>(text)
        RecordType.SENDER_NOTE -> json.decodeFromString<BackupRecord.SenderNote>(text)
        RecordType.CORRECTION_NOTE -> json.decodeFromString<BackupRecord.CorrectionNote>(text)
        RecordType.SPAM_NOTE -> json.decodeFromString<BackupRecord.SpamNote>(text)
        RecordType.SETTINGS -> json.decodeFromString<BackupRecord.Settings>(text)
        RecordType.END -> json.decodeFromString<BackupRecord.End>(text)
        RecordType.CHUNK -> chunkOf(payload)
    }
}

/**
 * A text can hold half of a character pair, and UTF-8 cannot. Written as an escape it comes back as it was;
 * written as it is it would come back as "?", and a restore would take it for another message.
 */
private fun escapeHalves(text: String): String {
    if (text.none { it.isSurrogate() }) return text
    val out = StringBuilder(text.length)
    var at = 0
    while (at < text.length) {
        val char = text[at]
        when {
            char.isHighSurrogate() && text
                .getOrNull(
                    at + 1,
                )?.isLowSurrogate() == true -> out.append(char).append(text[++at])

            char.isSurrogate() -> out.append("\\u").append(char.code.toString(radix = 16))

            else -> out.append(char)
        }
        at++
    }
    return out.toString()
}

private fun chunkPayload(chunk: BackupRecord.Chunk): ByteArray {
    val out = ByteArrayOutputStream(CHUNK_PREFIX + chunk.bytes.size)
    DataOutputStream(out).apply {
        writeInt(chunk.n)
        writeShort(chunk.part)
        writeInt(chunk.chunk)
        write(chunk.bytes)
    }
    return out.toByteArray()
}

private fun chunkOf(payload: ByteArray): BackupRecord.Chunk {
    if (payload.size < CHUNK_PREFIX) broken()
    val data = DataInputStream(payload.inputStream())
    val n = data.readInt()
    val part = data.readUnsignedShort()
    val chunk = data.readInt()
    return BackupRecord.Chunk(n, part, chunk, payload.copyOfRange(CHUNK_PREFIX, payload.size))
}
