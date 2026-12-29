// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The queries of Android's store, with every cursor closed by what reads it.

package com.itoolverse.sabsorted.data.store

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri

/** The store gave no cursor, which is a failed query and not an empty answer. */
private class NoCursorException : RuntimeException()

private class CursorCells(
    private val cursor: Cursor,
) : Cells {
    private fun index(column: String) = cursor.getColumnIndexOrThrow(column)

    override fun type(column: String) =
        when (cursor.getType(index(column))) {
            Cursor.FIELD_TYPE_NULL -> CellType.NULL
            Cursor.FIELD_TYPE_INTEGER -> CellType.INTEGER
            Cursor.FIELD_TYPE_FLOAT -> CellType.REAL
            Cursor.FIELD_TYPE_BLOB -> CellType.BLOB
            else -> CellType.TEXT
        }

    override fun string(column: String): String = cursor.getString(index(column))

    override fun integer(column: String) = cursor.getLong(index(column))

    override fun real(column: String) = cursor.getDouble(index(column))

    override fun blob(column: String): ByteArray = cursor.getBlob(index(column))
}

private class CursorRows(
    private val cursor: Cursor,
) : OpenRows {
    override val count get() = cursor.count
    override val row = CellRow(CursorCells(cursor))

    override fun next() = cursor.moveToNext()

    override fun close() = cursor.close()
}

private fun ContentResolver.source(uri: Uri) =
    RowSource { columns, selection, order ->
        CursorRows(query(uri, columns, selection, null, order) ?: throw NoCursorException())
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
