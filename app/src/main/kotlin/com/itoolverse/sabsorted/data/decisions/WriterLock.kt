// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import kotlinx.coroutines.sync.Mutex

/** The one lock under which derived.db is written (DATA-34). One for the process. */
class WriterLock {
    private val mutex = Mutex()

    /** Not to be taken again by [work], which would wait for itself. */
    suspend fun <T> withLock(work: suspend () -> T): T {
        mutex.lock()
        try {
            return work()
        } finally {
            mutex.unlock()
        }
    }
}
