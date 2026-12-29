// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

import androidx.sqlite.SQLITE_DATA_BLOB
import androidx.sqlite.SQLITE_DATA_FLOAT
import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLITE_DATA_NULL
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.itoolverse.sabsorted.data.model.MessageKind
import org.junit.Assert.assertEquals
import org.junit.Test

// As SQL literals: dates as a store can hold them, in a column of the store's own type.
private val ODD_DATES =
    listOf("NULL", "''", "'null'", "'123'", "1.5", "0", "-7", "'made-up'", "'0123'", "'0x1A'", "' 9x'", "x'3435'") +
        listOf("5", "5", "1000", "1700000000000", "'9999999999999999999'", "9000000000000000000", "-9e18")

/** The selection and order that page the store, run by a real SQLite. */
class PagingSqlTest {
    private fun read(
        db: SQLiteConnection,
        kind: MessageKind,
        after: StorePosition.At?,
        max: Int,
    ): List<StorePosition.At> {
        val where = afterSelection(kind, after)?.let { "WHERE $it" }.orEmpty()
        val sql = "SELECT _id, date FROM messages $where ORDER BY ${newestFirstOrder(kind)} LIMIT $max"
        return db.prepare(sql).use { statement ->
            buildList {
                while (statement.step()) {
                    // The conversion the app applies to a cursor.
                    val row = CellRow(StatementCells(statement))
                    val stub = if (kind == MessageKind.SMS) smsStub(row) else mmsStub(row)
                    add(StorePosition.At(stub.dateMs, stub.ref.id))
                }
            }
        }
    }

    private fun walk(
        kind: MessageKind,
        limit: Int,
    ): List<Long> {
        val db = BundledSQLiteDriver().open(":memory:")
        db.execSQL("CREATE TABLE messages (_id INTEGER PRIMARY KEY, date INTEGER)")
        ODD_DATES.forEach { db.execSQL("INSERT INTO messages (date) VALUES ($it)") }
        var position = StorePosition()
        val ids = mutableListOf<Long>()
        do {
            val at = if (kind == MessageKind.SMS) position.sms else position.mms
            val rows = read(db, kind, at, limit + 1)
            val none = emptyList<StorePosition.At>()
            val isSms = kind == MessageKind.SMS
            val page = mergePage(if (isSms) rows else none, if (isSms) none else rows, position, limit) { it }
            ids += page.items.map { it.id }
            position = page.next
        } while (!page.isLast && ids.size <= ODD_DATES.size)
        db.close()
        return ids
    }

    @Test
    fun everyRowIsPagedOnceWhateverItsDateHolds() {
        val all = (1L..ODD_DATES.size).toList()

        MessageKind.entries.forEach { kind ->
            listOf(1, 2, 7).forEach { limit ->
                assertEquals("$kind at limit $limit", all, walk(kind, limit).sorted())
            }
        }
    }
}

private class StatementCells(
    private val statement: SQLiteStatement,
) : Cells {
    private fun index(column: String) = statement.getColumnNames().indexOf(column)

    // The columns not selected read as empty.
    override fun type(column: String) = if (index(column) < 0) CellType.NULL else typeOf(index(column))

    private fun typeOf(index: Int) =
        when (statement.getColumnType(index)) {
            SQLITE_DATA_NULL -> CellType.NULL
            SQLITE_DATA_INTEGER -> CellType.INTEGER
            SQLITE_DATA_FLOAT -> CellType.REAL
            SQLITE_DATA_BLOB -> CellType.BLOB
            else -> CellType.TEXT
        }

    override fun string(column: String) = if (type(column) == CellType.NULL) null else statement.getText(index(column))

    override fun integer(column: String) = statement.getLong(index(column))

    override fun real(column: String) = statement.getDouble(index(column))

    override fun blob(column: String) = statement.getBlob(index(column))
}
