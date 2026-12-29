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

/** The store gave no cursor, which is a failed query and not an empty answer. */
internal class NoCursorException : RuntimeException()

/**
 * A row or value could not be read for what it holds, not for the state of the store. [error] tells one such
 * cause from another and holds nothing of the message.
 */
internal class UnreadableValueException(
    val error: String,
) : RuntimeException()

/** Whether [message], of a database error, says that a row or value is too big to be read. */
internal fun saysTooBig(message: String?): Boolean =
    message != null && ("Row too big" in message || "SQLITE_TOOBIG" in message)

// Without its id a row is not the same row, and without its date paging would go to the wrong place.
private val NEVER_GIVEN_UP = setOf("_id", "date")

/**
 * At most [max] rows, each read by [read], even where the store ignores a limit in [order]. Where they cannot
 * be read together, each is read by itself. A column of a row is left null only when it keeps failing with the
 * same [UnreadableValueException] while the store answers; the id and the date never are. Every other error
 * is thrown, so that a store that fails for a moment never gives a row with less in it.
 *
 * Where `_id` is asked for, a row without one of 1 or more is no row of the store and is never given.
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
        val ids = together(arrayOf("_id"), selection, order, max) { checkNotNull(it.number("_id")) }
        ids.map { read(alone(it, columns)) }
    }

private fun <T> RowSource.together(
    columns: Array<String>,
    selection: String?,
    order: String?,
    max: Int,
    read: (Row) -> T,
): List<T> =
    open(columns, selection, order).use { rows ->
        val hasId = "_id" in columns
        val list =
            buildList {
                while (size < max && rows.next()) {
                    if (hasId) requireId(rows.row)
                    add(read(rows.row))
                }
            }
        // A cursor whose store went away ends early and raises no error.
        if (list.size < max && list.size < rows.count) throw UnsteadyStoreException()
        list
    }

// An empty window reads as NULL on Android 8, the id included.
private fun requireId(row: Row) {
    if ((row.number("_id") ?: 0) < 1) throw UnsteadyStoreException()
}

/**
 * [read] for a query that asked for [ids]: a row with another id is not one of them. Where only this shows
 * it, the rows are read one by one, and one that still has another id fails the answer.
 */
internal fun <T> onlyOf(
    ids: Set<Long>?,
    read: (Row) -> T,
): (Row) -> T =
    { row ->
        if (ids != null && row.number("_id") !in ids) throw UnsteadyStoreException()
        read(row)
    }

/** The row with [id], which has to be there still. */
private fun RowSource.one(
    id: Long,
    asked: Array<String>,
): Row =
    together(asked, "_id=$id", null, 1, onlyOf(setOf(id).takeIf { "_id" in asked }) { it.copied(asked) })
        .firstOrNull() ?: throw UnsteadyStoreException()

/** The row with [id] read by itself, and column by column where it cannot be read whole for what it holds. */
@Suppress("SwallowedException") // The columns are read instead, and tell it again.
private fun RowSource.alone(
    id: Long,
    columns: Array<String>,
): Row =
    try {
        one(id, columns)
    } catch (e: UnreadableValueException) {
        val values = columns.associateWith { value(id, it) }
        KeptRow(values + ("_id" to (id.toString() to id)))
    }

/** The text and number of one column, both null when it is given up. */
private fun RowSource.value(
    id: Long,
    column: String,
): Pair<String?, Long?> {
    fun ask() = one(id, arrayOf(column)).let { it.text(column) to it.number(column) }

    return try {
        ask()
    } catch (first: UnreadableValueException) {
        if (column in NEVER_GIVEN_UP) throw first
        // The store has to answer a plain read in between, or the error may be its own.
        one(id, arrayOf("_id"))
        try {
            ask()
        } catch (second: UnreadableValueException) {
            if (second.error != first.error) throw second
            null to null
        }
    }
}
