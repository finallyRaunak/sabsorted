// The choices of a file that are few enough to hold: rules, lists, chats and settings. Those of single
// messages are read as they come.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupFileException
import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.backup.file.FileProblem

// Far more than a person makes. Beyond it the file is not ours.
private const val MOST_CHOICES = 50_000

// A few of them can be very long, so what they take in all is bounded too.
private const val MOST_CHOICE_CHARS = 8_000_000L

internal class FileChoices {
    val senders = mutableListOf<BackupRecord.SenderNote>()
    val corrections = mutableListOf<BackupRecord.CorrectionNote>()
    val spam = mutableListOf<BackupRecord.SpamNote>()
    val chats = mutableListOf<BackupRecord.ChatNote>()
    var settings: Map<String, String> = emptyMap()
        private set

    /** Those beyond what is held. */
    var dropped = 0
        private set

    private var chars = 0L

    val hasRules: Boolean get() = listOf(senders, corrections, spam, chats).any { it.isNotEmpty() }

    fun take(record: BackupRecord) {
        when (record) {
            is BackupRecord.SenderNote -> hold(senders, record)
            is BackupRecord.CorrectionNote -> hold(corrections, record)
            is BackupRecord.SpamNote -> hold(spam, record)
            is BackupRecord.ChatNote -> hold(chats, record)
            is BackupRecord.Settings -> takeSettings(record)
            else -> Unit
        }
    }

    // These take the place of any before.
    private fun takeSettings(record: BackupRecord.Settings) {
        count(charsOf(record) - charsOf(BackupRecord.Settings(settings)))
        settings = record.values
    }

    private fun count(more: Long) {
        chars += more
        if (chars > MOST_CHOICE_CHARS) throw BackupFileException(FileProblem.OVER_LIMIT)
    }

    private fun <T : BackupRecord> hold(
        list: MutableList<T>,
        item: T,
    ) {
        if (list.size >= MOST_CHOICES) {
            dropped++
            return
        }
        count(charsOf(item))
        list += item
    }
}
