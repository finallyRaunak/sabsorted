package com.itoolverse.sabsorted.backup.restore

import com.itoolverse.sabsorted.backup.file.BackupRecord
import com.itoolverse.sabsorted.data.decisions.PAGE

private const val CHARS_BETWEEN_LOOKS = 1024L * 1024

/**
 * Looks at the free space while a file is gone through, before what is counted is written down: at the first
 * record, and again after so many records or so much of them, whatever their kind.
 */
internal class RoomCheck(
    private val phone: RestorePhone,
) {
    private var records = PAGE
    private var chars = 0L

    fun before(record: BackupRecord) {
        records++
        chars += charsOf(record)
        if (records < PAGE && chars < CHARS_BETWEEN_LOOKS) return
        if (!phone.hasRoom(chars)) throw Halt(RestoreProblem.STORAGE_FULL)
        records = 0
        chars = 0
    }
}
