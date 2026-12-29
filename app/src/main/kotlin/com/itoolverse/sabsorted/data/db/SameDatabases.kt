// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.user.UserDatabase
import java.util.concurrent.atomic.AtomicReference

/**
 * [databases] as each was when first met here: one that has replaced it since is not to be had. For work in
 * several steps that must not put what it read of one file together with another. The databases are only told
 * apart by it, never used outside the work they are handed to.
 */
internal class SameDatabases(
    private val databases: DatabaseAccess,
) : DatabaseAccess by databases {
    private val derivedMet = AtomicReference<DerivedDatabase>()
    private val userMet = AtomicReference<UserDatabase>()

    override suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? =
        databases.derived { if (derivedMet.isTheOne(it)) Answered(work(it)) else null }?.value

    override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? =
        databases.user { if (userMet.isTheOne(it)) Answered(work(it)) else null }?.value

    private fun <T> AtomicReference<T>.isTheOne(database: T) = compareAndSet(null, database) || get() === database

    // Tells an answer of null from no answer.
    private class Answered<T>(
        val value: T,
    )
}
