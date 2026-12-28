// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.storage

import android.system.Os
import android.system.OsConstants
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** How a number is committed. [wire] is the name a command uses. */
internal enum class CommitMode(
    val wire: String,
) {
    /** SQLite as the data model wants it for user decisions. */
    FULL("full"),

    /** The control: SQLite that does not flush. */
    OFF("off"),

    /** A file replaced by write, flush, rename, flush of the directory. */
    FILE("file"),

    /** The same without the flush of the directory. */
    FILE_NO_DIR_SYNC("file-nodirsync"),
    ;

    val isFile get() = this == FILE || this == FILE_NO_DIR_SYNC
}

internal const val DATABASE_NAME = "commit.db"
internal const val NUMBER_NAME = "number"

private const val TRUNCATE_JOURNAL = 10
private const val SYNCHRONOUS_FULL = 2L
private const val SYNCHRONOUS_OFF = 0L

/**
 * Refuses a connection that does not have the settings [mode] asks for, as read back from it.
 * Returns what is logged: 10 for `journal_mode=TRUNCATE` plus the `synchronous` value.
 */
internal fun openedValue(
    mode: CommitMode,
    journal: String,
    synchronous: Long,
): Long {
    check(journal.equals("truncate", ignoreCase = true))
    check(synchronous == if (mode == CommitMode.OFF) SYNCHRONOUS_OFF else SYNCHRONOUS_FULL)
    return TRUNCATE_JOURNAL + synchronous
}

/** A target and what it reports of its settings, -1 for a file. */
internal class OpenTarget(
    val opened: Long,
    private val target: CommitTarget,
) : CommitTarget by target

/** What is found after a restart: [highest] number, and one of the verdicts below. */
internal data class CheckResult(
    val highest: Long,
    val verdict: Long,
)

internal const val NONE_FOUND = -1L
internal const val VERDICT_OK = 0L

/** The file opens but is not whole. A negative verdict is the SQLite error code, negated. */
internal const val VERDICT_NOT_OK = 1L
internal const val VERDICT_MISSING = 2L

/** An error that names no SQLite code. */
internal const val VERDICT_UNKNOWN_ERROR = 3L

private val ERROR_CODE = Regex("""Error code: (\d+)""")

/** The code alone: the message of an exception could quote content. */
internal fun sqliteVerdict(error: Throwable): Long {
    val code = ERROR_CODE.find(error.message.orEmpty())
    return if (code == null) VERDICT_UNKNOWN_ERROR else -code.groupValues[1].toLong()
}

/** The two flushes of a file replacement, apart so that a test can see their order. */
internal interface FileSteps {
    fun flush(out: FileOutputStream)

    fun syncDirectory(directory: File)
}

internal object DeviceFileSteps : FileSteps {
    override fun flush(out: FileOutputStream) = out.fd.sync()

    override fun syncDirectory(directory: File) {
        val descriptor = Os.open(directory.path, OsConstants.O_RDONLY, 0)
        try {
            Os.fsync(descriptor)
        } finally {
            Os.close(descriptor)
        }
    }
}

/** DATA-38: write a new file, flush it, rename it over the old one, then flush the directory. */
internal fun replaceFile(
    file: File,
    text: String,
    syncDirectory: Boolean,
    steps: FileSteps = DeviceFileSteps,
) {
    val temporary = File(file.path + ".tmp")
    FileOutputStream(temporary).use {
        it.write(text.toByteArray())
        steps.flush(it)
    }
    if (!temporary.renameTo(file)) throw IOException("rename")
    if (syncDirectory) steps.syncDirectory(checkNotNull(file.parentFile))
}

/**
 * A new, empty target in [directory]. Whatever the mode, the empty state and its directory
 * entries are flushed, so that a later loss is a loss of commits and of nothing else.
 */
internal fun openTarget(
    directory: File,
    mode: CommitMode,
): OpenTarget {
    directory.deleteRecursively()
    check(directory.mkdirs())
    val target = if (mode.isFile) fileTarget(directory, mode) else sqliteTarget(directory, mode)
    // The folder itself and the two above it, up to the app's files.
    generateSequence(directory) { it.parentFile }.take(FOLDERS).forEach(DeviceFileSteps::syncDirectory)
    return target
}

private const val FOLDERS = 3

private fun fileTarget(
    directory: File,
    mode: CommitMode,
): OpenTarget {
    val file = File(directory, NUMBER_NAME)
    replaceFile(file, "0\n", syncDirectory = true)
    return OpenTarget(
        -1,
        object : CommitTarget {
            override fun commit(number: Long) = replaceFile(file, "$number\n", mode == CommitMode.FILE)

            override fun close() = Unit
        },
    )
}

/** One connection, `journal_mode=TRUNCATE`, one transaction for each number. */
private fun sqliteTarget(
    directory: File,
    mode: CommitMode,
): OpenTarget {
    val db = BundledSQLiteDriver().open(File(directory, DATABASE_NAME).path)
    db.textRows("PRAGMA journal_mode=TRUNCATE")
    db.execSQL("PRAGMA synchronous=FULL")
    db.execSQL("CREATE TABLE n(v INTEGER PRIMARY KEY)")
    if (mode == CommitMode.OFF) db.execSQL("PRAGMA synchronous=OFF")
    val opened =
        openedValue(
            mode,
            db.textRows("PRAGMA journal_mode").first(),
            db.textRows("PRAGMA synchronous").first().toLong(),
        )
    val insert = db.prepare("INSERT INTO n(v) VALUES(?)")
    return OpenTarget(
        opened,
        object : CommitTarget {
            override fun commit(number: Long) {
                db.execSQL("BEGIN IMMEDIATE")
                insert.bindLong(1, number)
                insert.step()
                insert.reset()
                db.execSQL("COMMIT")
            }

            override fun close() {
                insert.close()
                db.close()
            }
        },
    )
}

private fun SQLiteConnection.textRows(sql: String): List<String> =
    prepare(sql).use { statement ->
        buildList { while (statement.step()) add(statement.getText(0)) }
    }

/** A whole file holds one number and a line break. */
internal fun checkFile(file: File): CheckResult {
    if (!file.exists()) return CheckResult(NONE_FOUND, VERDICT_MISSING)
    val text = file.readText()
    val number = if (text.endsWith('\n')) text.dropLast(1).toLongOrNull() else null
    return if (number == null) CheckResult(NONE_FOUND, VERDICT_NOT_OK) else CheckResult(number, VERDICT_OK)
}

/** Opens, runs `integrity_check`, and counts: numbers 1 to the highest must all be there. */
internal fun checkDatabase(file: File): CheckResult {
    // Opening would create it, and hide that it is gone.
    if (!file.exists()) return CheckResult(NONE_FOUND, VERDICT_MISSING)
    return runCatching {
        BundledSQLiteDriver().open(file.path).use { db ->
            val whole = db.textRows("PRAGMA integrity_check") == listOf("ok")
            db.prepare("SELECT COALESCE(MAX(v), 0), COUNT(*) FROM n").use {
                it.step()
                val highest = it.getLong(0)
                CheckResult(highest, if (whole && it.getLong(1) == highest) VERDICT_OK else VERDICT_NOT_OK)
            }
        }
    }.getOrElse { CheckResult(NONE_FOUND, sqliteVerdict(it)) }
}
