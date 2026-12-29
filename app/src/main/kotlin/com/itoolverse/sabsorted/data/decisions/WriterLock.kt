// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The one lock under which derived.db is written (DATA-34). One for the process.
 *
 * The order, everywhere: this lock, then `user { }`, then `derived { }` of the databases. `derived { }` is never
 * called inside a transaction of user.db, and user.db is never written inside `derived { }`. A decision takes
 * no lock here: only its catch-up does, after its transaction.
 */
class WriterLock {
    private val mutex = Mutex()

    /** Whether somebody holds it now. */
    val isHeld: Boolean get() = mutex.isLocked

    /** Not to be taken again by [work], which would wait for itself. */
    suspend fun <T> withLock(work: suspend () -> T): T = mutex.withLock { work() }
}
