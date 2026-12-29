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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.UUID

/**
 * Hands out both databases, one instance of each to all callers. One keeper in a process. Nothing on the way
 * of an incoming message uses it.
 *
 * [derived] and [user] run their work with an open database, or return null without running it when there is
 * none: it cannot be opened now, or it is being replaced. They return null as well when damage was met before
 * the work ended, also when the work ended well: what it wrote may be in the file set aside, so the caller
 * does it again. And they return null when the work failed for full storage, a read or write error or a lock;
 * the database has then rolled it back. Other errors of the work reach the caller.
 *
 * The database must not be used after the work returns, as it may be closed by then, and a spent one waits
 * for all work on it to end. So never collect a flow of a DAO inside [derived] or [user]: use
 * [observeDerived] and [observeUser]. Never call [derived] inside a transaction of user.db: a loss found then
 * would be noted inside that transaction, and two callers could wait for each other.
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

    private val changes = MutableStateFlow(0L)
    private val userDatabase =
        KeptDatabase(io, decisions::open, decisions::setAsideDamaged, changes, refusing = decisions::settingAside)
    private val derivedDatabase = KeptDatabase(io, derivedFile::open, { derivedFile.damaged() }, changes)

    suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? = derivedDatabase.use(work)

    suspend fun <T> user(work: suspend (UserDatabase) -> T): T? = userDatabase.use(work)

    /**
     * The values of [query] for as long as this is collected, from each database in turn, and null while there
     * is none. It lets go of a damaged one at once. After a null it goes on by itself once a database has been
     * opened or dropped; it never tries again on a timer, so where none can be opened it waits for the next
     * call that succeeds. A failure of the query for full storage or a read error gives null in the same way;
     * other errors of the query end the flow.
     */
    fun <T> observeDerived(query: (DerivedDatabase) -> Flow<T>): Flow<T?> = derivedDatabase.observe(query)

    /** [observeDerived], on user.db. */
    fun <T> observeUser(query: (UserDatabase) -> Flow<T>): Flow<T?> = userDatabase.observe(query)

    /** For the end of a test, or of the process. Call it with no work running and nothing collected. */
    fun close() {
        derivedDatabase.close()
        userDatabase.close()
    }

    private suspend fun noteLoss() = user { it.dao().markDerivedLost(clock()) } != null
}
