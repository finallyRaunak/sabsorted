// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// One open database that many callers share.

package com.itoolverse.sabsorted.data.db

import androidx.room3.RoomDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class Opened<D : RoomDatabase>(
    val database: D,
    val health: Health,
) {
    /** Callers inside their work. Changed only under the lock. */
    var users = 0
}

/**
 * [open] makes the database, or gives null when there is none to be had now. A spent one is closed when its
 * last user has left, and [retire] is then called if it was damaged. While [refusing] is true nobody waits
 * for it. [changes] goes up when one has been opened and when one has been dropped.
 */
internal class KeptDatabase<D : RoomDatabase>(
    private val io: CoroutineDispatcher,
    private val open: suspend () -> Opened<D>?,
    private val retire: suspend () -> Unit,
    val changes: MutableStateFlow<Long>,
    private val refusing: () -> Boolean = { false },
) {
    private val lock = Mutex()

    @Volatile private var current: Opened<D>? = null

    @Volatile private var retiring = false

    /** Goes up when work of [use] has ended on a database that is still good. Observers do not raise it. */
    val used = MutableStateFlow(0L)

    /** Work that ends after damage was met answers null, as what it wrote may be in the file set aside. */
    suspend fun <T> use(work: suspend (D) -> T): T? =
        holding { held ->
            val answer = work(held.database)
            if (!held.health.spent) used.update { it + 1 }
            answer.takeUnless { held.health.damaged }
        }

    /** [use], for work that has to know when the database is spent. */
    suspend fun <T> holding(work: suspend (Opened<D>) -> T): T? {
        var mine: Opened<D>? = null
        try {
            // Not cancellable, and kept in a variable: a caller that is cancelled here must still be counted
            // out again, and what was opened must not be lost.
            withContext(NonCancellable + io) { mine = take() }
            currentCoroutineContext().ensureActive()
            return mine?.let { work(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception, // Whatever a closed or damaged one throws.
        ) {
            if (mine?.health?.spent == true || isNotNow(e)) return null
            throw e
        } finally {
            mine?.let { withContext(NonCancellable + io) { leave(it) } }
        }
    }

    fun close() {
        current?.database?.close()
        current = null
    }

    /** Null without waiting while a spent one is in use or on its way out: a user of it may be the caller. */
    private suspend fun take(): Opened<D>? {
        if (retiring || refusing() || current?.isHeldSpent() == true) return null
        return lock.withLock {
            val opened =
                current ?: open()?.also {
                    current = it
                    changed()
                }
            when {
                opened == null -> null

                !opened.health.spent -> opened.also { it.users++ }

                // Spent with nobody inside.
                else -> null.also { if (opened.users == 0) drop(opened) }
            }
        }
    }

    private fun Opened<D>.isHeldSpent() = health.spent && users > 0

    private suspend fun leave(mine: Opened<D>) {
        lock.withLock {
            mine.users--
            if (mine.users == 0 && mine.health.spent && current === mine) drop(mine)
        }
    }

    private suspend fun drop(opened: Opened<D>) {
        retiring = true
        try {
            current = null
            opened.database.close()
            if (opened.health.damaged) retire()
        } finally {
            // In this order: whoever the change wakes must not find it still retiring.
            retiring = false
            changed()
        }
    }

    private fun changed() = changes.update { it + 1 }
}
