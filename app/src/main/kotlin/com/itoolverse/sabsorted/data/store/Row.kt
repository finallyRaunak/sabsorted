// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The values of a row, each read the same way whatever the store put in the column. Nothing here touches Android.

package com.itoolverse.sabsorted.data.store

/** One row of an answer, by column name. Null where the store holds nothing. */
internal interface Row {
    fun text(column: String): String?

    fun number(column: String): Long?
}

/** What a column holds, whatever it was declared to hold. */
internal enum class CellType { NULL, INTEGER, REAL, TEXT, BLOB }

/**
 * The raw values of a row. The number and BLOB getters are called only for a value of their type; [string] is
 * also called where the type says NULL.
 */
internal interface Cells {
    fun type(column: String): CellType

    fun string(column: String): String?

    fun integer(column: String): Long

    fun real(column: String): Double

    fun blob(column: String): ByteArray
}

internal class CellRow(
    private val cells: Cells,
) : Row {
    override fun text(column: String): String? =
        when (cells.type(column)) {
            // A cursor also says NULL for a row that did not fit its window, and only getting the string of such
            // a field throws. So a NULL is believed once that has given nothing.
            CellType.NULL -> cells.string(column)

            // Asking a cursor for the string of a BLOB throws.
            CellType.BLOB -> String(cells.blob(column), Charsets.UTF_8)

            else -> cells.string(column)
        }

    // As CAST(value AS INTEGER) in SQLite, which orders and compares the dates.
    override fun number(column: String): Long? =
        when (cells.type(column)) {
            CellType.NULL -> {
                cells.string(column)
                null
            }

            CellType.INTEGER -> {
                cells.integer(column)
            }

            CellType.REAL -> {
                cells.real(column).toLong()
            }

            CellType.TEXT, CellType.BLOB -> {
                wholeNumber(text(column).orEmpty())
            }
        }
}

private val LEADING_NUMBER = Regex("^[ \\t\\n\\u000B\\u000C\\r]*([+-]?[0-9]+)")

/** The whole number at the start of [text], 0 where there is none, the nearest Long where it is too large. */
private fun wholeNumber(text: String): Long {
    val digits = LEADING_NUMBER.find(text)?.groupValues?.get(1) ?: return 0
    return digits.toLongOrNull() ?: if (digits.startsWith('-')) Long.MIN_VALUE else Long.MAX_VALUE
}

/** The same values kept aside, to be read after the cursor has moved on or closed. */
internal fun Row.copied(columns: Array<String>): Row = KeptRow(columns.associateWith { text(it) to number(it) })

internal class KeptRow(
    private val values: Map<String, Pair<String?, Long?>>,
) : Row {
    override fun text(column: String) = values[column]?.first

    override fun number(column: String) = values[column]?.second
}
