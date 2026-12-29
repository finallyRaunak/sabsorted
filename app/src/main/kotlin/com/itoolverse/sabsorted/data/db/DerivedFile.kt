// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// derived.db: opened, and made again when it is lost. The loss is written into user.db before anything of
// the old file is removed.

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteDriver
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * [noteLoss] sets `derived_lost_at` if an import had finished, and returns false when user.db cannot be
 * written: then nothing is removed. Not safe for calls at once.
 */
internal class DerivedFile(
    private val file: File,
    private val driver: SQLiteDriver,
    private val files: SafeFiles,
    private val noteLoss: suspend () -> Boolean,
) {
    private var broken = false

    fun damaged() {
        broken = true
    }

    /** Null when there is no database to be had now; the next call tries again. */
    suspend fun open(): Opened<DerivedDatabase>? =
        orNull {
            files.folderOf(file).mkdirs()
            val existing = if (broken || !holdsTables()) null else openOrNull()
            existing ?: if (broken && noteLoss()) remake() else null
        }

    /**
     * Null with [broken] set when it cannot be opened for what it holds, or for its version. Throws when the
     * failure says nothing about the file.
     */
    private suspend fun openOrNull(): Opened<DerivedDatabase>? {
        val health = Health()
        val database = openDerived(file.path, DamageWatch(driver, health))
        var opened = false
        try {
            database.dao().count()
            opened = !health.spent
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception, // Room throws many kinds.
        ) {
            if (isNotNow(e)) throw e
        } finally {
            if (!opened) database.close()
        }
        broken = !opened
        return if (opened) Opened(database, health) else null
    }

    /** False, with [broken] set, for a file that is missing, empty, cut to nothing or damaged. */
    private fun holdsTables(): Boolean {
        val holds =
            file.length() > 0L &&
                try {
                    driver.open(file.path).use { it.userVersion() != 0L }
                } catch (e: CancellationException) {
                    throw e
                } catch (
                    @Suppress("TooGenericExceptionCaught") e: Exception, // As above.
                ) {
                    if (isNotNow(e)) throw e
                    false
                }
        broken = !holds
        return holds
    }

    private suspend fun remake(): Opened<DerivedDatabase>? {
        // The database first: a log left alone is dropped with the next new file, never applied to it.
        databaseFiles(file).forEach(files::delete)
        files.sync(files.folderOf(file))
        return openOrNull()
    }
}
