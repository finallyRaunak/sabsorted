// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.execSQL

/** Every connection of [inner] writes zeros over what is removed, so removed words do not stay in the file. */
class GuardedDriver(
    private val inner: SQLiteDriver,
) : SQLiteDriver {
    override val hasConnectionPool: Boolean get() = inner.hasConnectionPool

    override fun open(fileName: String): SQLiteConnection {
        val connection = inner.open(fileName)
        runCatching { connection.execSQL("PRAGMA secure_delete = 1") }
            .onFailure { connection.close() }
            .getOrThrow()
        return connection
    }
}
