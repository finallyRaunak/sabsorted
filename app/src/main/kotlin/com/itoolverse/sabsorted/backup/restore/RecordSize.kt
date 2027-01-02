// How much of a record is held or written: its texts and bytes. A file is a stranger's, so what is gathered of it
// is bounded by this and not only by how many there are.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord

internal fun charsOf(record: BackupRecord): Long =
    when (record) {
        is BackupRecord.Sms -> {
            length(record.address, record.body)
        }

        is BackupRecord.Mms -> {
            mmsChars(record)
        }

        is BackupRecord.Chunk -> {
            record.bytes.size.toLong()
        }

        is BackupRecord.MessageNote -> {
            length(record.kind, record.fingerprint, record.exactPrint, record.country, record.correctedCategory)
        }

        is BackupRecord.ChatNote -> {
            length(record.chatKey)
        }

        is BackupRecord.SenderNote -> {
            length(record.senderKey, record.list)
        }

        is BackupRecord.CorrectionNote -> {
            length(record.senderKey, record.category)
        }

        is BackupRecord.SpamNote -> {
            length(record.ruleType, record.value)
        }

        is BackupRecord.Settings -> {
            record.values.entries.sumOf { length(it.key, it.value) }
        }

        is BackupRecord.Manifest, is BackupRecord.End -> {
            0
        }
    }

private fun length(vararg texts: String?): Long = texts.sumOf { it?.length?.toLong() ?: 0 }

private fun mmsChars(record: BackupRecord.Mms): Long =
    length(record.subject) +
        record.addresses.sumOf { length(it.address) } +
        record.parts.sumOf { length(it.type, it.name, it.text) }
