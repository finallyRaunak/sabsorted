// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.fake

import com.itoolverse.sabsorted.data.db.DatabaseAccess
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.user.UserDatabase
import kotlinx.coroutines.flow.Flow

/**
 * Databases that a test opened itself, and which are never replaced. Every failure reaches the caller. Either
 * can be taken away.
 */
open class OpenDatabases(
    private val openUser: () -> UserDatabase,
    private val openDerived: () -> DerivedDatabase,
) : DatabaseAccess {
    var userThere = true
    var derivedThere = true

    override suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? =
        if (derivedThere) work(openDerived()) else null

    override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? = if (userThere) work(openUser()) else null

    override fun <T> observeDerived(query: (DerivedDatabase) -> Flow<T>): Flow<T?> = query(openDerived())

    override fun <T> observeUser(query: (UserDatabase) -> Flow<T>): Flow<T?> = query(openUser())
}
