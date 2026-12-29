// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Both databases as their users reach them.

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.flow.Flow

/**
 * What [DatabaseKeeper] gives to those who read and write; its description of the four functions, and of the
 * order in which [user] and [derived] may be nested, holds for every implementation. Nobody keeps a database
 * beyond the work it was handed to.
 */
interface DatabaseAccess {
    suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T?

    suspend fun <T> user(work: suspend (UserDatabase) -> T): T?

    fun <T> observeDerived(query: (DerivedDatabase) -> Flow<T>): Flow<T?>

    fun <T> observeUser(query: (UserDatabase) -> Flow<T>): Flow<T?>
}

/** A database that was needed was not to be had. */
class DatabaseUnavailable : Exception("database unavailable")

// Tells an answer of null from no answer.
private class GivenAnswer<T>(
    val value: T,
)

/** [DatabaseAccess.derived] for work that cannot be left out: its answer, or [DatabaseUnavailable]. */
internal suspend fun <T> DatabaseAccess.requireDerived(work: suspend (DerivedDatabase) -> T): T =
    (derived { GivenAnswer(work(it)) } ?: throw DatabaseUnavailable()).value

/**
 * Asked before rows are written by what was read of user.db: throws once that file is no longer to be had, as
 * when damage was met in it meanwhile.
 */
internal suspend fun DatabaseAccess.requireUserThere() {
    if (user { true } != true) throw DatabaseUnavailable()
}

/** As [requireDerived], on user.db. */
internal suspend fun <T> DatabaseAccess.requireUser(work: suspend (UserDatabase) -> T): T =
    (user { GivenAnswer(work(it)) } ?: throw DatabaseUnavailable()).value
