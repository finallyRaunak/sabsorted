// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.backup

import com.itoolverse.sabsorted.lab.LabArea
import com.itoolverse.sabsorted.lab.LabLog
import com.itoolverse.sabsorted.lab.LabStep
import java.io.IOException
import java.io.InputStream

/** How a file was looked for or reached: the id of FOUND, and of ERROR. */
internal const val WAY_WRITE = 0L
internal const val WAY_MEDIA_STORE = 1L
internal const val WAY_PATH = 2L
internal const val WAY_TREE = 3L
internal const val WAY_FILE = 4L
internal const val WAY_PICKED = 5L

/** The id of the RESULT that says which folder was picked; 1 to 7 are those of `backup_timing`. */
internal const val PICKED_FOLDER = 8L

// Error values. 1 to 6 are BackupFailure in its order, plus one.
private const val ERROR_MEMORY = 100L
private const val ERROR_NO_KEY = 101L
private const val ERROR_IO = 102L
internal const val ERROR_NO_FILE = 103L
private const val ERROR_NOT_ALLOWED = 104L
private const val ERROR_OTHER = 105L

internal class NoStoredKey : IllegalStateException()

internal fun errorCode(error: Throwable): Long =
    when (error) {
        is BackupException -> error.failure.ordinal + 1L
        is OutOfMemoryError -> ERROR_MEMORY
        is NoStoredKey -> ERROR_NO_KEY
        is IOException -> ERROR_IO
        is SecurityException -> ERROR_NOT_ALLOWED
        else -> ERROR_OTHER
    }

/** The code only: an exception's message could quote a file. */
internal fun logFailure(
    log: LabLog,
    way: Long,
    error: Throwable,
) = log.add(LabArea.BACKUP, LabStep.ERROR, id = way, value = errorCode(error))

/** Reads a whole file. OPENED holds the message count and the digest. */
internal fun openAndLog(
    log: LabLog,
    way: Long,
    passphrase: String,
    open: () -> InputStream,
) {
    runCatching { open().use { BackupReader.read(it, BackupReader.passphrase(passphrase)) } }
        .onSuccess { log.add(LabArea.BACKUP, LabStep.OPENED, id = it.messages.toLong(), value = it.digest) }
        .onFailure { logFailure(log, way, it) }
}

/** FOUND holds how many files one way shows (-1: it cannot look). Then the newest is opened. */
internal fun findAndOpen(
    log: LabLog,
    way: Long,
    passphrase: String?,
    find: () -> List<FoundBackup>?,
) {
    runCatching(find)
        .onFailure { logFailure(log, way, it) }
        .onSuccess { files ->
            log.add(LabArea.BACKUP, LabStep.FOUND, id = way, value = files?.size?.toLong() ?: -1)
            val newest = files?.firstOrNull()
            if (newest != null && passphrase != null) openAndLog(log, way, passphrase, newest.open)
        }
}
