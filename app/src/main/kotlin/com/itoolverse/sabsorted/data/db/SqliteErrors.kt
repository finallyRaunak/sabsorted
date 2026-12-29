// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Which failures mean that a database file is damaged, and which say nothing about what it holds.

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import java.io.IOException

private val ERROR_CODE = Regex("""Error code: (\d+)""")

/** The low byte of an extended code is the code itself. */
private const val PRIMARY = 0xFF

private const val BUSY = 5
private const val LOCKED = 6
private const val NO_MEMORY = 7
private const val READ_ONLY = 8
private const val IO_ERROR = 10
private const val CORRUPT = 11
private const val FULL = 13
private const val CANNOT_OPEN = 14
private const val NOT_A_DATABASE = 26

/** DATA-39. */
private val DAMAGE = setOf(CORRUPT, NOT_A_DATABASE)

private val NOT_NOW = setOf(BUSY, LOCKED, NO_MEMORY, READ_ONLY, IO_ERROR, FULL, CANNOT_OPEN)

/** The code alone is read: the message could quote content. */
private fun codes(error: Throwable): Sequence<Int> =
    generateSequence(error) { it.cause }
        .filterIsInstance<SQLiteException>()
        .mapNotNull { ERROR_CODE.find(it.message.orEmpty()) }
        .map { it.groupValues[1].toInt() and PRIMARY }

internal fun isDamage(error: Throwable) = codes(error).any { it in DAMAGE }

/** The file may be fine: try again later. */
internal fun isNotNow(error: Throwable) =
    codes(error).any { it in NOT_NOW } || generateSequence(error) { it.cause }.any { it is IOException }

/**
 * Calls [onDamage] when a connection of [inner] meets damage. So damage is put on the database whose file it
 * is, also when the caller was working on both or caught the error.
 */
internal class DamageWatch(
    private val inner: SQLiteDriver,
    private val onDamage: () -> Unit,
) : SQLiteDriver {
    override val hasConnectionPool: Boolean get() = inner.hasConnectionPool

    override fun open(fileName: String): SQLiteConnection {
        val connection = watched { inner.open(fileName) }
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement {
                val statement = watched { connection.prepare(sql) }
                return object : SQLiteStatement by statement {
                    override fun step(): Boolean = watched { statement.step() }
                }
            }
        }
    }

    private fun <T> watched(work: () -> T): T =
        try {
            work()
        } catch (e: SQLiteException) {
            if (isDamage(e)) onDamage()
            throw e
        }
}
