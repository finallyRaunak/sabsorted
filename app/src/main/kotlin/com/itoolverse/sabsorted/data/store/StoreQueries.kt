// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The queries of Android's store, with every cursor closed by what reads it.

package com.itoolverse.sabsorted.data.store

import android.content.ContentResolver
import android.database.Cursor
import android.database.sqlite.SQLiteBlobTooBigException
import android.database.sqlite.SQLiteException
import android.net.Uri

private const val TOO_BIG = "too big"
private const val NOT_IN_WINDOW = "not in the window"

// A store in another process throws a plain SQLiteException for a row too big, as it does for a locked
// database, so there only its message tells them apart. The message is dropped here.
@Suppress("SwallowedException") // Its message could quote a message.
private fun <T> marked(query: () -> T): T =
    try {
        query()
    } catch (e: SQLiteBlobTooBigException) {
        throw UnreadableValueException(TOO_BIG)
    } catch (e: SQLiteException) {
        throw if (saysTooBig(e.message)) UnreadableValueException(TOO_BIG) else e
    }

// Reading a value of a row that did not fit the cursor's window throws IllegalStateException on some versions.
@Suppress("SwallowedException") // Its message could quote a message.
private fun <T> value(read: () -> T): T =
    try {
        marked(read)
    } catch (e: IllegalStateException) {
        throw UnreadableValueException(NOT_IN_WINDOW)
    }

private class CursorCells(
    private val cursor: Cursor,
) : Cells {
    private fun index(column: String) = cursor.getColumnIndexOrThrow(column)

    override fun type(column: String): CellType {
        val index = index(column)
        return when (value { cursor.getType(index) }) {
            Cursor.FIELD_TYPE_NULL -> CellType.NULL
            Cursor.FIELD_TYPE_INTEGER -> CellType.INTEGER
            Cursor.FIELD_TYPE_FLOAT -> CellType.REAL
            Cursor.FIELD_TYPE_BLOB -> CellType.BLOB
            else -> CellType.TEXT
        }
    }

    override fun string(column: String): String? = value { cursor.getString(index(column)) }

    override fun integer(column: String) = value { cursor.getLong(index(column)) }

    override fun real(column: String) = value { cursor.getDouble(index(column)) }

    override fun blob(column: String): ByteArray = value { cursor.getBlob(index(column)) }
}

private class CursorRows(
    private val cursor: Cursor,
) : OpenRows {
    override val count get() = marked { cursor.count }
    override val row = CellRow(CursorCells(cursor))

    override fun next() = marked { cursor.moveToNext() }

    override fun close() = cursor.close()
}

private fun ContentResolver.source(uri: Uri) =
    RowSource { columns, selection, order ->
        CursorRows(marked { query(uri, columns, selection, null, order) } ?: throw NoCursorException())
    }

/** The rows of [uri], read as [RowSource.rows] does. */
@Suppress("LongParameterList") // The parts of one query.
internal fun <T> ContentResolver.rows(
    uri: Uri,
    columns: Array<String>,
    selection: String?,
    order: String?,
    max: Int = Int.MAX_VALUE,
    read: (Row) -> T,
): List<T> = source(uri).rows(columns, selection, order, max, read)

internal fun ContentResolver.rowCount(
    uri: Uri,
    selection: String?,
): Int = source(uri).open(arrayOf("_id"), selection, null).use { it.count }
