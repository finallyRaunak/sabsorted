// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import java.io.Closeable
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

internal const val MAX_JSON_BYTES = 4_194_304
internal const val MAX_ATTACHMENT_BYTES = 33_554_432
internal const val CHUNK_BYTES = 65_536

/** n (4), part index (2) and chunk index (4). */
internal const val CHUNK_PREFIX = 10

@Suppress("MagicNumber") // The numbers of the data model.
enum class RecordType(
    val code: Int,
) {
    MANIFEST(1),
    SMS(2),
    MMS(3),
    ATTACHMENT_CHUNK(4),
    END(11),
}

/** What was written, or read and found complete. [digest] is the start of SHA-256 over all records. */
data class BackupSummary(
    val messages: Int,
    val records: Int,
    val digest: Long,
)

/** A digest over records as they stand in the file: length, type and payload. */
internal class RecordDigest {
    private val sha = MessageDigest.getInstance("SHA-256")

    fun add(
        type: Int,
        payload: ByteArray,
        size: Int = payload.size,
    ) {
        sha.update(
            ByteBuffer
                .allocate(Int.SIZE_BYTES + 1)
                .putInt(size)
                .put(type.toByte())
                .array(),
        )
        sha.update(payload, 0, size)
    }

    fun first8(): Long = ByteBuffer.wrap(sha.digest()).long
}

/**
 * Writes one backup into [out]: header, then the Tink stream of the gzip of the records. Both are
 * streamed. A file closed without [finish] has no END and is refused by the reader.
 */
class BackupWriter(
    out: OutputStream,
    key: BackupKey,
    createdAt: Long,
    appVersion: String,
) : Closeable {
    private val data: DataOutputStream
    private val digest = RecordDigest()
    private val counts = sortedMapOf<Int, Int>()

    init {
        val check = BackupKey.keyCheck(key.bytes)
        val header = BackupHeader(key.settings, key.salt, createdAt, appVersion, check).encode()
        out.write(header)
        data = DataOutputStream(GZIPOutputStream(backupCipher(key.bytes).newEncryptingStream(out, header)))
        record(
            RecordType.MANIFEST,
            mapOf("created_at" to createdAt, "app_version" to appVersion, "rule_version" to 1, "recipe" to 1),
        )
    }

    fun record(
        type: RecordType,
        fields: Map<String, Any>,
    ) {
        val payload = jsonBytes(fields)
        check(payload.size <= MAX_JSON_BYTES)
        put(type, payload, payload.size)
    }

    /** The bytes of one part, straight after its MMS record, in pieces of 64 KiB. */
    fun attachment(
        n: Int,
        partIndex: Int,
        bytes: InputStream,
    ) {
        val payload = ByteArray(CHUNK_PREFIX + CHUNK_BYTES)
        val prefix = ByteBuffer.wrap(payload, 0, CHUNK_PREFIX)
        prefix.putInt(n).putShort(partIndex.toShort())
        var chunk = 0
        var total = 0L
        while (true) {
            var filled = 0
            while (filled < CHUNK_BYTES) {
                val count = bytes.read(payload, CHUNK_PREFIX + filled, CHUNK_BYTES - filled)
                if (count < 0) break
                filled += count
            }
            if (filled == 0) return
            total += filled
            check(total <= MAX_ATTACHMENT_BYTES)
            prefix.putInt(CHUNK_PREFIX - Int.SIZE_BYTES, chunk++)
            put(RecordType.ATTACHMENT_CHUNK, payload, CHUNK_PREFIX + filled)
        }
    }

    fun finish(): BackupSummary {
        val messages = messages()
        record(RecordType.END, mapOf("messages" to messages, "counts" to counts.mapKeys { it.key.toString() }))
        data.close()
        return BackupSummary(messages, counts.values.sum(), digest.first8())
    }

    override fun close() = data.close()

    private fun messages() = (counts[RecordType.SMS.code] ?: 0) + (counts[RecordType.MMS.code] ?: 0)

    private fun put(
        type: RecordType,
        payload: ByteArray,
        size: Int,
    ) {
        data.writeInt(size)
        data.writeByte(type.code)
        data.write(payload, 0, size)
        digest.add(type.code, payload, size)
        // END does not count itself.
        if (type != RecordType.END) counts.merge(type.code, 1, Int::plus)
    }
}
