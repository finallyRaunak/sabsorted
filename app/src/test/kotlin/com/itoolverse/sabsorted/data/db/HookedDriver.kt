// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

fun sqliteError(code: Int) = SQLiteException("Error code: $code, message: made up")

/**
 * [onStep] is told of each statement before it steps, and may throw. When [answer] gives rows for a
 * statement's text, they are what it returns.
 */
class HookedDriver(
    private val onStep: (String) -> Unit = {},
    private val answer: (String) -> List<String>? = { null },
    private val inner: SQLiteDriver = GuardedDriver(BundledSQLiteDriver()),
) : SQLiteDriver {
    override fun open(fileName: String): SQLiteConnection {
        val connection = inner.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement {
                val statement = connection.prepare(sql)
                return object : SQLiteStatement by statement {
                    private var rows: List<String>? = null
                    private var next = 0
                    private var asked = false

                    override fun step(): Boolean {
                        onStep(sql)
                        if (!asked) rows = answer(sql)
                        asked = true
                        val faked = rows ?: return statement.step()
                        return next++ < faked.size
                    }

                    override fun getText(index: Int): String = rows?.get(next - 1) ?: statement.getText(index)

                    override fun reset() {
                        next = 0
                        asked = false
                        rows = null
                        statement.reset()
                    }
                }
            }
        }
    }
}
