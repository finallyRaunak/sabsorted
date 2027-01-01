// The choices of a file that are few enough to hold: rules, lists, chats and settings. Those of single
// messages are read as they come.

package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord

// Far more than a person makes. Beyond it the file is not ours.
private const val MOST_CHOICES = 50_000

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

    val hasRules: Boolean get() = listOf(senders, corrections, spam, chats).any { it.isNotEmpty() }

    fun take(record: BackupRecord) {
        when (record) {
            is BackupRecord.SenderNote -> hold(senders, record)
            is BackupRecord.CorrectionNote -> hold(corrections, record)
            is BackupRecord.SpamNote -> hold(spam, record)
            is BackupRecord.ChatNote -> hold(chats, record)
            is BackupRecord.Settings -> settings = record.values
            else -> Unit
        }
    }

    private fun <T> hold(
        list: MutableList<T>,
        item: T,
    ) {
        if (list.size < MOST_CHOICES) list += item else dropped++
    }
}
