// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.fake

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

/** Remembers the statements prepared through it, to ask SQLite how it runs them. */
class RecordingDriver(
    private val inner: SQLiteDriver = BundledSQLiteDriver(),
) : SQLiteDriver {
    val statements = mutableListOf<String>()

    override fun open(fileName: String): SQLiteConnection {
        val connection = inner.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement {
                synchronized(statements) { statements += sql }
                return connection.prepare(sql)
            }
        }
    }

    /** The plan of each statement recorded that reads [table], made on the file at [path]. */
    fun plansOf(
        path: String,
        table: String,
    ): List<List<String>> {
        val connection = inner.open(path)
        val reading = synchronized(statements) { statements.filter { "FROM $table" in it }.distinct() }
        val plans =
            reading.map { sql ->
                connection.prepare("EXPLAIN QUERY PLAN $sql").use { statement ->
                    buildList { while (statement.step()) add(statement.getText(statement.getColumnCount() - 1)) }
                }
            }
        connection.close()
        return plans
    }
}
