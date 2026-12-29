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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** [damaged] is set as soon as any connection of [database] meets damage. */
internal class Opened<D : RoomDatabase>(
    val database: D,
    val damaged: AtomicBoolean,
) {
    /** Callers inside their work. Changed only under the lock. */
    var users = 0
}

/**
 * [open] makes the database, or gives null when there is none to be had now. A damaged one is closed when its
 * last user has left, and only then is [retire] called. While [refusing] is true nobody waits for it.
 */
internal class KeptDatabase<D : RoomDatabase>(
    private val io: CoroutineDispatcher,
    private val open: suspend () -> Opened<D>?,
    private val retire: suspend () -> Unit,
    private val refusing: () -> Boolean = { false },
) {
    private val lock = Mutex()

    @Volatile private var current: Opened<D>? = null

    @Volatile private var retiring = false

    suspend fun <T> use(work: suspend (D) -> T): T? {
        var mine: Opened<D>? = null
        try {
            // Not cancellable, and kept in a variable: a caller that is cancelled here must still be counted
            // out again, and what was opened must not be lost.
            withContext(NonCancellable + io) { mine = take() }
            currentCoroutineContext().ensureActive()
            return mine?.let { work(it.database) }
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception, // Whatever a closed or damaged one throws.
        ) {
            if (mine?.damaged?.get() == true || isNotNow(e)) return null
            throw e
        } finally {
            mine?.let { withContext(NonCancellable + io) { leave(it) } }
        }
    }

    fun close() {
        current?.database?.close()
        current = null
    }

    /** Null without waiting while a damaged one is in use or on its way out: a user of it may be the caller. */
    private suspend fun take(): Opened<D>? {
        if (retiring || refusing() || current?.isHeldDamaged() == true) return null
        return lock.withLock {
            val opened = current ?: open()?.also { current = it }
            when {
                opened == null -> null

                !opened.damaged.get() -> opened.also { it.users++ }

                // Damage met with nobody inside.
                else -> null.also { if (opened.users == 0) drop(opened) }
            }
        }
    }

    private fun Opened<D>.isHeldDamaged() = damaged.get() && users > 0

    private suspend fun leave(mine: Opened<D>) {
        lock.withLock {
            mine.users--
            if (mine.users == 0 && mine.damaged.get() && current === mine) drop(mine)
        }
    }

    private suspend fun drop(opened: Opened<D>) {
        retiring = true
        try {
            current = null
            opened.database.close()
            retire()
        } finally {
            retiring = false
        }
    }
}
