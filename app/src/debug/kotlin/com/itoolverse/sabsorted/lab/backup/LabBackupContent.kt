// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import com.itoolverse.sabsorted.lab.seedMessages
import java.io.InputStream
import kotlin.random.Random

private const val ATTACHMENT_SEED = 1

/** [count] text messages of the practice set and one picture message with a made-up attachment. */
internal class MadeUpContent(
    val count: Int,
    val attachmentBytes: Int,
    val nowMillis: Long,
) {
    fun writeTo(writer: BackupWriter) {
        seedMessages(count, nowMillis).forEachIndexed { index, message ->
            writer.record(
                RecordType.SMS,
                mapOf(
                    "n" to index + 1,
                    "address" to message.sender,
                    "body" to message.body,
                    "date" to message.receivedAtMillis,
                    "date_sent" to message.receivedAtMillis,
                    "box" to "inbox",
                    "read" to true,
                    "sim_slot" to message.simSlot,
                ),
            )
        }
        writePicture(writer, count + 1)
    }

    private fun writePicture(
        writer: BackupWriter,
        n: Int,
    ) {
        val from = mapOf("role" to "from", "address" to "+915550000002")
        val text = mapOf("index" to 0, "type" to "text/plain", "text" to "Made-up picture message")
        val picture = mapOf("index" to 1, "type" to "image/jpeg", "name" to "made-up.jpg", "size" to attachmentBytes)
        writer.record(
            RecordType.MMS,
            mapOf(
                "n" to n,
                "addresses" to listOf(from),
                "date" to nowMillis,
                "box" to "inbox",
                "read" to true,
                "subject" to "Made-up",
                "parts" to listOf(text, picture),
                "sim_slot" to 0,
            ),
        )
        writer.attachment(n, 1, noise(attachmentBytes))
    }
}

/** [size] bytes that do not compress, made as they are read. */
private fun noise(size: Int): InputStream =
    object : InputStream() {
        private val random = Random(ATTACHMENT_SEED)
        private var left = size

        override fun read(): Int =
            if (left > 0) {
                random
                    .nextInt()
                    .toUByte()
                    .toInt()
                    .also { left-- }
            } else {
                -1
            }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int,
        ): Int {
            if (left == 0) return -1
            val count = minOf(length, left)
            random.nextBytes(buffer, offset, offset + count)
            left -= count
            return count
        }
    }

/** A file of this app that does not exist yet, or has nothing in it. */
class NewBackup(
    val name: String,
    /** Closing it forces the bytes to storage. */
    val output: () -> java.io.OutputStream,
    val input: () -> InputStream,
    /** Makes the checked file visible. */
    val publish: () -> Unit,
    val delete: () -> Unit,
)

/**
 * Steps 4 and 5 of the data model: write, close, reopen and decrypt everything. Only a checked file
 * is kept. Logs WRITTEN and VERIFIED, each with the message count and the digest.
 */
internal fun runBackup(
    file: NewBackup,
    key: BackupKey,
    appVersion: String,
    content: MadeUpContent,
    log: LabLog,
): BackupSummary =
    runCatching {
        val written =
            file.output().use { out ->
                BackupWriter(out, key, content.nowMillis, appVersion).use {
                    content.writeTo(it)
                    it.finish()
                }
            }
        log.add(LabArea.BACKUP, LabStep.WRITTEN, id = written.messages.toLong(), value = written.digest)
        val read = file.input().use { BackupReader.read(it, { key.bytes }) }
        if (read != written) refuse(BackupFailure.DAMAGED)
        file.publish()
        log.add(LabArea.BACKUP, LabStep.VERIFIED, id = read.messages.toLong(), value = read.digest)
        read
    }.onFailure { file.delete() }.getOrThrow()
