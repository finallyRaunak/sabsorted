// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

private const val MAX_RECORDS = 5_000_000
private const val MAX_PARTS = 100
private const val RECORD_PREFIX = 5
private const val GZIP_HEADER = 10
private const val GZIP_TRAILER = 8

/** Reads a whole backup. It returns only for a file that is complete by the data model's rule. */
object BackupReader {
    fun passphrase(passphrase: String): (BackupHeader) -> ByteArray =
        { BackupKey.derive(passphrase, it.salt, it.settings) }

    /** [onRecord] sees records as they are read, before the file is known to be complete. */
    fun read(
        input: InputStream,
        keyFor: (BackupHeader) -> ByteArray,
        onRecord: (Int, ByteArray) -> Unit = { _, _ -> },
    ): BackupSummary {
        val source = Source(input)
        val (header, headerBytes) = BackupHeader.read(source)
        val key = keyFor(header)
        if (!MessageDigest.isEqual(BackupKey.keyCheck(key), header.keyCheck)) refuse(BackupFailure.WRONG_PASSPHRASE)
        return try {
            val plain = Counted(backupCipher(key).newDecryptingStream(source, headerBytes))
            Gzip(plain).use { Records(it, onRecord).readAll().also { _ -> it.requireNothingAfter(plain) } }
        } catch (failed: BackupException) {
            throw failed
        } catch (ignored: IOException) {
            // The storage failing to read says nothing about the file.
            source.failure?.let { throw it }
            // Its message is dropped. A segment that does not authenticate, or a cut file, ends here.
            refuse(BackupFailure.DAMAGED)
        } catch (ignored: GeneralSecurityException) {
            refuse(BackupFailure.DAMAGED)
        }
    }
}

/** Remembers that the storage itself failed, which the layers above report like damage. */
private class Source(
    input: InputStream,
) : FilterInputStream(input) {
    var failure: IOException? = null
        private set

    override fun read(): Int = noting { super.read() }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int = noting { super.read(buffer, offset, length) }

    private fun noting(read: () -> Int): Int =
        try {
            read()
        } catch (failed: IOException) {
            failure = failed
            throw failed
        }
}

private class Counted(
    input: InputStream,
) : FilterInputStream(input) {
    var count = 0L
        private set

    override fun read(): Int = super.read().also { if (it >= 0) count++ }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int = super.read(buffer, offset, length).also { if (it > 0) count += it }
}

private class Gzip(
    input: InputStream,
) : GZIPInputStream(input) {
    /**
     * GZIPInputStream ignores bytes after its end and may stop before the last segment. So the rest
     * is read, to authenticate it, and the plain length must be exactly one gzip member.
     */
    fun requireNothingAfter(plain: Counted) {
        val rest = ByteArray(CHUNK_BYTES)
        while (plain.read(rest) >= 0) {
            // Only counted.
        }
        if (plain.count != GZIP_HEADER + inf.bytesRead + GZIP_TRAILER) refuse(BackupFailure.DAMAGED)
    }
}

private class Records(
    private val input: InputStream,
    private val onRecord: (Int, ByteArray) -> Unit,
) {
    private val digest = RecordDigest()
    private val counts = sortedMapOf<Int, Int>()
    private var seen = 0

    // The message and part that chunks may follow.
    private var mms: Long? = null
    private var part = -1
    private var chunk = 0L
    private var partBytes = 0L

    // For each part of that message that states a size: the bytes still to come.
    private val owed = mutableMapOf<Long, Long>()

    fun readAll(): BackupSummary {
        while (true) {
            val prefix = ByteBuffer.wrap(bytes(RECORD_PREFIX))
            val length = prefix.int.toUInt().toLong()
            val type = prefix.get().toInt() and UByte.MAX_VALUE.toInt()
            if (++seen > MAX_RECORDS) refuse(BackupFailure.OVER_LIMIT)
            val limit =
                if (type == RecordType.ATTACHMENT_CHUNK.code) CHUNK_PREFIX + CHUNK_BYTES else MAX_JSON_BYTES
            // Before any memory is taken for it.
            if (length > limit) refuse(BackupFailure.OVER_LIMIT)
            val payload = bytes(length.toInt())
            digest.add(type, payload)
            if (seen == 1 && type != RecordType.MANIFEST.code) refuse(BackupFailure.DAMAGED)
            onRecord(type, payload)
            if (type == RecordType.END.code) return end(payload)
            counts.merge(type, 1, Int::plus)
            check(type, payload)
        }
    }

    private fun bytes(size: Int): ByteArray {
        val into = ByteArray(size)
        var at = 0
        while (at < size) {
            val count = input.read(into, at, size - at)
            if (count < 0) refuse(BackupFailure.DAMAGED)
            at += count
        }
        return into
    }

    private fun check(
        type: Int,
        payload: ByteArray,
    ) {
        if (type == RecordType.ATTACHMENT_CHUNK.code) {
            checkChunk(payload)
            return
        }
        endMessage()
        if (type == RecordType.MMS.code) {
            val fields = parseJson(payload)
            val parts = fields["parts"] as? List<*> ?: emptyList<Any>()
            if (parts.size > MAX_PARTS) refuse(BackupFailure.OVER_LIMIT)
            mms = fields["n"] as? Long ?: refuse(BackupFailure.DAMAGED)
            part = -1
            for (entry in parts.filterIsInstance<Map<*, *>>()) {
                val size = entry["size"] as? Long ?: continue
                owed[entry["index"] as? Long ?: refuse(BackupFailure.DAMAGED)] = size
            }
        }
    }

    /** No more chunks can follow: every stated size must have been reached. */
    private fun endMessage() {
        if (owed.values.any { it != 0L }) refuse(BackupFailure.DAMAGED)
        owed.clear()
        mms = null
    }

    private fun checkChunk(payload: ByteArray) {
        if (payload.size <= CHUNK_PREFIX) refuse(BackupFailure.DAMAGED)
        val prefix = ByteBuffer.wrap(payload)
        val n = prefix.int.toUInt().toLong()
        val index = prefix.short.toUShort().toInt()
        val number = prefix.int.toUInt().toLong()
        if (index >= MAX_PARTS) refuse(BackupFailure.OVER_LIMIT)
        if (index < part) refuse(BackupFailure.DAMAGED)
        if (index != part) {
            part = index
            chunk = 0
            partBytes = 0
        }
        if (n != mms || number != chunk) refuse(BackupFailure.DAMAGED)
        chunk++
        val size = payload.size - CHUNK_PREFIX
        partBytes += size
        if (partBytes > MAX_ATTACHMENT_BYTES) refuse(BackupFailure.OVER_LIMIT)
        val left = (owed[index.toLong()] ?: refuse(BackupFailure.DAMAGED)) - size
        if (left < 0) refuse(BackupFailure.DAMAGED)
        owed[index.toLong()] = left
    }

    private fun end(payload: ByteArray): BackupSummary {
        endMessage()
        val fields = parseJson(payload)
        val messages = (counts[RecordType.SMS.code] ?: 0) + (counts[RecordType.MMS.code] ?: 0)
        val stated = counts.entries.associate { it.key.toString() to it.value.toLong() }
        if (fields["counts"] != stated || fields["messages"] != messages.toLong()) refuse(BackupFailure.DAMAGED)
        // END is the last record.
        if (input.read() >= 0) refuse(BackupFailure.DAMAGED)
        return BackupSummary(messages, seen - 1, digest.first8())
    }
}
