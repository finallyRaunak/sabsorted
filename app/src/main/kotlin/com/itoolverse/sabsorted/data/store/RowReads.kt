// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Reading the rows of one query so that a row that cannot be read stops no other. Nothing here touches Android.

package com.itoolverse.sabsorted.data.store

import kotlin.coroutines.cancellation.CancellationException

/** The open answer of one query. [row] is the row that [next] moved to. */
internal interface OpenRows : AutoCloseable {
    val count: Int
    val row: Row

    fun next(): Boolean
}

/** One table of the store. Its rows have an `_id`. */
internal fun interface RowSource {
    /** Throws when the store gives no answer. */
    fun open(
        columns: Array<String>,
        selection: String?,
        order: String?,
    ): OpenRows
}

/** The answer was cut short, or a row went while it was read. Asking again can succeed. */
internal class UnsteadyStoreException : RuntimeException()

/**
 * At most [max] rows, each read by [read], even where the store ignores a limit in [order]. Where they cannot
 * be read together, each is read by itself, and of a row that still cannot, each column by itself: a column
 * that cannot be read is null.
 */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote a message.
internal fun <T> RowSource.rows(
    columns: Array<String>,
    selection: String?,
    order: String?,
    max: Int,
    read: (Row) -> T,
): List<T> =
    try {
        together(columns, selection, order, max, read)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        together(arrayOf("_id"), selection, order, max) { it.number("_id") ?: 0 }.map { read(alone(it, columns)) }
    }

private fun <T> RowSource.together(
    columns: Array<String>,
    selection: String?,
    order: String?,
    max: Int,
    read: (Row) -> T,
): List<T> =
    open(columns, selection, order).use { rows ->
        val list = buildList { while (size < max && rows.next()) add(read(rows.row)) }
        // A cursor whose store went away ends early and raises no error.
        if (list.size < max && list.size < rows.count) throw UnsteadyStoreException()
        list
    }

private fun RowSource.one(
    id: Long,
    asked: Array<String>,
): Row? = together(asked, "_id=$id", null, 1) { it.copied(asked) }.firstOrNull()

/** The row with [id] read by itself, and column by column where it cannot be read whole. */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote a message.
private fun RowSource.alone(
    id: Long,
    columns: Array<String>,
): Row =
    try {
        one(id, columns) ?: throw UnsteadyStoreException()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        byColumn(id, columns)
    }

@Suppress("TooGenericExceptionCaught", "SwallowedException") // Its message could quote a message.
private fun RowSource.byColumn(
    id: Long,
    columns: Array<String>,
): Row {
    val values =
        columns.associateWith { column ->
            try {
                one(id, arrayOf(column))?.let { it.text(column) to it.number(column) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: (null to null)
        }
    // Still there, so that the nulls stand for this row and not for a row or a store that has gone.
    if (one(id, arrayOf("_id")) == null) throw UnsteadyStoreException()
    return KeptRow(values + ("_id" to (id.toString() to id)))
}
