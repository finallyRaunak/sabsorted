// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Room gives a connection back only after its rollback; one that failed would leave all that write waiting for
 * good. A lock of another connection never makes it fail.
 */
class RollbackUnderLockTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a transaction is undone while another connection holds the file`() {
        listOf("WAL", "DELETE").forEach { mode ->
            val file = folder.root.resolve("made-up-$mode.db").path
            val driver = BundledSQLiteDriver()
            driver.open(file).use { holder ->
                driver.open(file).use { other ->
                    holder.execSQL("PRAGMA journal_mode = $mode")
                    holder.execSQL("CREATE TABLE t (n INTEGER)")
                    other.execSQL("PRAGMA busy_timeout = 0")

                    other.execSQL("BEGIN DEFERRED TRANSACTION")
                    other.countOf()
                    holder.execSQL("BEGIN IMMEDIATE TRANSACTION")
                    holder.execSQL("INSERT INTO t VALUES (1)")
                    assertThrows(SQLiteException::class.java) { other.execSQL("INSERT INTO t VALUES (2)") }
                    other.execSQL("ROLLBACK TRANSACTION")

                    assertEquals(mode, false, other.inTransaction())
                    holder.execSQL("END TRANSACTION")
                    assertEquals(mode, 1L, other.countOf())
                }
            }
        }
    }

    private fun SQLiteConnection.countOf(): Long =
        prepare("SELECT COUNT(*) FROM t").use {
            it.step()
            it.getLong(0)
        }
}
