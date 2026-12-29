// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.fake

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.data.db.GuardedDriver

private val WRITES = listOf("BEGIN", "END", "COMMIT", "INSERT", "UPDATE", "DELETE", "REPLACE")

/** Thrown where the process is meant to die. */
class Died : RuntimeException("made-up death")

/**
 * Counts every statement that begins, ends or writes. From the one numbered [dieAt] on, none of them runs,
 * as when the process is gone. One driver serves both databases, so the count runs over both.
 */
class CrashingDriver(
    private val inner: SQLiteDriver = GuardedDriver(BundledSQLiteDriver()),
) : SQLiteDriver {
    var dieAt = Int.MAX_VALUE

    var steps = 0
        private set

    /** Told of each counted statement before it runs, with its number. */
    var onStep: (step: Int, sql: String) -> Unit = { _, _ -> }

    val died: Boolean get() = steps >= dieAt

    override fun open(fileName: String): SQLiteConnection {
        val connection = inner.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement = watched(sql, connection.prepare(sql))
        }
    }

    private fun watched(
        sql: String,
        statement: SQLiteStatement,
    ): SQLiteStatement {
        if (WRITES.none { sql.trimStart().startsWith(it, ignoreCase = true) }) return statement
        return object : SQLiteStatement by statement {
            override fun step(): Boolean {
                // Room refreshes what it watches on its own thread, at no set moment. Those statements touch no
                // data, and counting them would give a step another statement in each run. Nothing waits for
                // that thread, and Room catches only what SQLite throws there: anything else would be found by a
                // later test.
                if (Thread.currentThread().name.contains("Room Invalidation")) {
                    if (died) throw SQLiteException("Error code: 10, message: the process ends here")
                } else {
                    if (++steps >= dieAt) throw Died()
                    onStep(steps, sql)
                }
                return statement.step()
            }
        }
    }
}
