package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord

// So that a batch of long notes is not held whole.
private const val MOST_NOTE_CHARS = 500_000

/** The notes of a file gathered for one hold. */
internal class NoteBatch {
    val notes = mutableListOf<BackupRecord.MessageNote>()

    var chars = 0L
        private set

    /** True when they are to be written now. */
    fun add(note: BackupRecord.MessageNote): Boolean {
        notes += note
        chars += charsOf(note)
        return notes.size >= NOTES_AT_ONCE || chars >= MOST_NOTE_CHARS
    }

    fun clear() {
        notes.clear()
        chars = 0
    }
}
