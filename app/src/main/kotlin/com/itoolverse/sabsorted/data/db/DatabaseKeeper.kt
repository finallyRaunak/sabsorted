// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The only owner of the open databases.

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.settings.PhoneStateRepository
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.util.UUID

/**
 * Hands out both databases, one instance of each to all callers. One keeper in a process. Nothing on the way
 * of an incoming message uses it.
 *
 * [derived] and [user] run their work with an open database, or return null without running it when there is
 * none: it cannot be opened now, or it is damaged and being replaced. They return null as well when the work
 * failed for that, or for full storage or a read or write error; the database has then rolled it back. Other
 * errors of the work reach the caller.
 *
 * The database must not be used after the work returns: it may be closed by then. A damaged one waits for
 * all work on it to end, so work that never ends, such as collecting a flow, holds its replacement up.
 *
 * A damaged user.db is moved to a numbered folder in [damagedFolder] and `userDataSetAsideAt` is set; the new
 * one has a new `generation_id`. A lost derived.db is made again, after `derived_lost_at`.
 */
@Suppress("LongParameterList") // Each is one thing the outside world gives.
class DatabaseKeeper(
    folder: File,
    damagedFolder: File,
    phoneState: PhoneStateRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    newGenerationId: () -> String = { UUID.randomUUID().toString() },
    driver: SQLiteDriver = GuardedDriver(BundledSQLiteDriver()),
    files: SafeFiles = SafeFiles(),
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val decisions =
        DecisionsFile(
            file = File(folder, "user.db"),
            damaged = damagedFolder,
            derived = File(folder, "derived.db"),
            phoneState = phoneState,
            clock = clock,
            newGenerationId = newGenerationId,
            driver = driver,
            files = files,
        )
    private val derivedFile = DerivedFile(File(folder, "derived.db"), driver, files, ::noteLoss)

    private val userDatabase =
        KeptDatabase(io, decisions::open, decisions::setAsideDamaged, refusing = decisions::settingAside)
    private val derivedDatabase = KeptDatabase(io, derivedFile::open, { derivedFile.damaged() })

    suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? = derivedDatabase.use(work)

    suspend fun <T> user(work: suspend (UserDatabase) -> T): T? = userDatabase.use(work)

    /** For the end of a test, or of the process. Call it with no work running. */
    fun close() {
        derivedDatabase.close()
        userDatabase.close()
    }

    private suspend fun noteLoss() = user { it.dao().markDerivedLost(clock()) } != null
}
