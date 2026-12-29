// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.receive

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID

private const val TRIED = 1
private const val ALERTED = 2
private const val DIGEST_BYTES = 32
private const val SUFFIX = ".held"

/** Flags, length and checksum, in front of the message. */
internal const val RECORD_HEADER = 1 + Int.SIZE_BYTES + DIGEST_BYTES

/** A message kept by the app itself, with how far it got. [ref] says where it is kept. */
class HeldSms(
    val sms: IncomingSms,
    val tried: Boolean,
    val alerted: Boolean,
    val ref: String,
) {
    override fun toString() = "HeldSms(tried=$tried, alerted=$alerted)"
}

/** Somewhere a message refused by Android's store is kept. The marks are written in place. */
interface HoldPlace {
    /** Only what was written whole. */
    fun complete(): List<HeldSms>

    fun markTried(h: HeldSms)

    fun markAlerted(h: HeldSms)

    /** Takes the alerted mark back: recovery is to alert it again. */
    fun markUnalerted(h: HeldSms)

    fun remove(h: HeldSms)
}

/**
 * The bytes of one kept message. The flags stay outside the checksum, so that a mark is one byte
 * written over another. Text is kept as UTF-16, so that it comes back exactly.
 */
internal object HeldRecord {
    fun encode(sms: IncomingSms): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).run {
            writeLong(sms.arrivedAt)
            writeLong(sms.sentAt)
            writeInt(sms.subId)
            listOf(sms.sender, sms.body).forEach {
                writeInt(it.length)
                writeChars(it)
            }
        }
        val payload = bytes.toByteArray()
        return ByteBuffer
            .allocate(RECORD_HEADER + payload.size)
            .put(0)
            .putInt(payload.size)
            .put(digest(payload))
            .put(payload)
            .array()
    }

    /** Null unless [bytes] from [offset] on hold a whole record. */
    @Suppress("ReturnCount")
    fun decode(
        bytes: ByteArray,
        offset: Int,
        ref: String,
    ): HeldSms? {
        if (bytes.size - offset < RECORD_HEADER) return null
        val buffer = ByteBuffer.wrap(bytes, offset, bytes.size - offset)
        val flags = buffer.get().toInt()
        val length = buffer.getInt()
        val expected = ByteArray(DIGEST_BYTES).also { buffer.get(it) }
        if (length <= 0 || length > buffer.remaining()) return null
        val payload = ByteArray(length).also { buffer.get(it) }
        if (!digest(payload).contentEquals(expected)) return null
        val data = DataInputStream(ByteArrayInputStream(payload))
        val arrivedAt = data.readLong()
        val sentAt = data.readLong()
        val subId = data.readInt()
        val (sender, body) = List(2) { String(CharArray(data.readInt()) { data.readChar() }) }
        val sms = IncomingSms(sender, body, arrivedAt, sentAt, subId)
        return HeldSms(sms, flags and TRIED != 0, flags and ALERTED != 0, ref)
    }

    /** Sets a mark of the record that starts at [offset] of [file] and forces it to disk. */
    fun mark(
        file: File,
        offset: Long,
        tried: Boolean,
        alerted: Boolean,
    ) {
        val flags = (if (tried) TRIED else 0) or (if (alerted) ALERTED else 0)
        RandomAccessFile(file, "rw").use {
            it.seek(offset)
            val old = it.read()
            it.seek(offset)
            it.write(old or flags)
            it.fd.sync()
        }
    }

    fun unalert(
        file: File,
        offset: Long,
    ) {
        RandomAccessFile(file, "rw").use {
            it.seek(offset)
            val old = it.read()
            it.seek(offset)
            it.write(old and ALERTED.inv())
            it.fd.sync()
        }
    }

    private fun digest(payload: ByteArray) = MessageDigest.getInstance("SHA-256").digest(payload)
}

/** One file for each message, complete or absent: written aside, forced to disk, then renamed. */
class HeldFiles(
    private val directory: File,
) : HoldPlace {
    /** False when it could not be written, such as on a full disk. */
    fun write(sms: IncomingSms): Boolean {
        val name = UUID.randomUUID().toString()
        val temporary = File(directory, "$name.tmp")
        val written =
            runCatching {
                directory.mkdirs()
                FileOutputStream(temporary).use {
                    it.write(HeldRecord.encode(sms))
                    it.fd.sync()
                }
                check(temporary.renameTo(File(directory, name + SUFFIX))) { "lab" }
            }.isSuccess
        if (written) syncDirectory() else temporary.delete()
        return written
    }

    override fun complete(): List<HeldSms> =
        directory
            .listFiles { file -> file.name.endsWith(SUFFIX) }
            .orEmpty()
            .mapNotNull { file -> runCatching { HeldRecord.decode(file.readBytes(), 0, file.name) }.getOrNull() }
            .sortedBy { it.sms.arrivedAt }

    override fun markTried(h: HeldSms) = mark(h, tried = true, alerted = false)

    override fun markAlerted(h: HeldSms) = mark(h, tried = false, alerted = true)

    override fun markUnalerted(h: HeldSms) {
        val file = File(directory, h.ref)
        if (file.exists()) HeldRecord.unalert(file, 0)
    }

    // A mark may come after the file is gone, and must not bring it back.
    private fun mark(
        h: HeldSms,
        tried: Boolean,
        alerted: Boolean,
    ) {
        val file = File(directory, h.ref)
        if (file.exists()) HeldRecord.mark(file, 0, tried, alerted)
    }

    fun delete(h: HeldSms) {
        File(directory, h.ref).delete()
        syncDirectory()
    }

    override fun remove(h: HeldSms) = delete(h)

    // So that the new name itself outlives a power cut, where the system allows it.
    private fun syncDirectory() {
        runCatching { FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }
}
