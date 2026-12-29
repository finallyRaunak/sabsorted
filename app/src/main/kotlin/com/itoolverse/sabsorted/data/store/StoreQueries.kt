// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The queries of Android's store, with every cursor closed here.

package com.itoolverse.sabsorted.data.store

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri

/** The store gave no cursor, which is a failed query and not an empty answer. */
private class NoCursorException : RuntimeException()

private class CursorRow(
    private val cursor: Cursor,
) : Row {
    override fun text(column: String): String? {
        val index = cursor.getColumnIndexOrThrow(column)
        return if (cursor.isNull(index)) null else cursor.getString(index)
    }

    override fun number(column: String): Long? {
        val index = cursor.getColumnIndexOrThrow(column)
        return if (cursor.isNull(index)) null else cursor.getLong(index)
    }
}

/** At most [max] rows, each read by [read], even where the store ignores a limit in [order]. */
@Suppress("LongParameterList") // The parts of one query.
internal fun <T> ContentResolver.rows(
    uri: Uri,
    columns: Array<String>,
    selection: String?,
    order: String?,
    max: Int = Int.MAX_VALUE,
    read: (Row) -> T,
): List<T> =
    cursorOf(uri, columns, selection, order).use { cursor ->
        val row = CursorRow(cursor)
        buildList {
            while (size < max && cursor.moveToNext()) add(read(row))
        }
    }

internal fun ContentResolver.rowCount(
    uri: Uri,
    selection: String?,
): Int = cursorOf(uri, arrayOf("_id"), selection, null).use { it.count }

private fun ContentResolver.cursorOf(
    uri: Uri,
    columns: Array<String>,
    selection: String?,
    order: String?,
): Cursor = query(uri, columns, selection, null, order) ?: throw NoCursorException()
