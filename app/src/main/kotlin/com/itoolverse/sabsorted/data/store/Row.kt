// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.store

/** One row of an answer, by column name. Null where the store holds nothing. */
internal interface Row {
    fun text(column: String): String?

    fun number(column: String): Long?
}

/** The same values kept aside, to be read after the cursor has moved on or closed. */
internal fun Row.copied(columns: Array<String>): Row {
    val values = columns.associateWith { text(it) }
    return object : Row {
        override fun text(column: String) = values[column]

        override fun number(column: String) = values[column]?.toLongOrNull()
    }
}
