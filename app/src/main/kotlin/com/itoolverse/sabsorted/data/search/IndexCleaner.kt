// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.search

import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteException
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.SyncKey

/**
 * Takes the words of removed messages out of the index file and its log (DATA-25). The caller holds the lock
 * under which derived.db is written, so that no removal comes between the clean and the end of the job.
 */
class IndexCleaner(
    private val databases: DatabaseAccess,
) {
    /**
     * False when the clean is still due: a reader held the log up, SQLite failed, as on a full disk, or the
     * database is not available.
     */
    suspend fun run(): Boolean =
        try {
            databases.derived(::clean) == true
        } catch (ignored: SQLiteException) {
            false
        }

    private suspend fun clean(database: DerivedDatabase): Boolean {
        if (database.dao().state(SyncKey.INDEX_CLEANUP_DUE) == null) return true
        val isBusy =
            database.useWriterConnection { connection ->
                // Merges the index into one, which drops what was removed.
                connection.usePrepared("INSERT INTO search_index(search_index) VALUES('optimize')") { it.step() }
                connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") {
                    it.step()
                    it.getLong(0) != 0L
                }
            }
        if (!isBusy) database.search().cleanupDone()
        return !isBusy
    }
}
