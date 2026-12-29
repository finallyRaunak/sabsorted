// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What one open database has met that ends its use.

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import kotlinx.coroutines.CompletableDeferred

private const val ROLLBACK = "ROLLBACK TRANSACTION"

/** A database is spent when it has to be closed: its file is damaged, or a connection of it is lost. */
internal class Health {
    private val ended = CompletableDeferred<Unit>()

    @Volatile var damaged = false
        private set

    val spent get() = ended.isCompleted

    fun damaged() {
        damaged = true
        ended.complete(Unit)
    }

    fun connectionLost() {
        ended.complete(Unit)
    }

    suspend fun awaitSpent() = ended.await()
}

/**
 * Tells [health] what a connection of [inner] meets. So damage is put on the database whose file it is, also
 * when the caller was working on both or caught the error.
 *
 * It also closes a connection whose `ROLLBACK` failed and left the transaction open, and then reports no
 * failure for that statement: closing the connection is the rollback. Room 3.0.3 rolls such a connection
 * back before it takes it into its pool again, and when that throws it never takes it back, so every later
 * caller would wait for it without end (`PooledConnectionImpl.markRecycled` in `ConnectionPoolImpl.kt`). A
 * closed one says it is in no transaction, so Room takes it back, and the database is then opened again. A
 * `ROLLBACK` that cannot even be prepared, which takes running out of memory, is not covered.
 */
internal class DamageWatch(
    private val inner: SQLiteDriver,
    private val health: Health,
) : SQLiteDriver {
    override val hasConnectionPool: Boolean get() = inner.hasConnectionPool

    override fun open(fileName: String): SQLiteConnection = Watched(watched { inner.open(fileName) })

    private fun <T> watched(work: () -> T): T =
        try {
            work()
        } catch (e: SQLiteException) {
            if (isDamage(e)) health.damaged()
            throw e
        }

    private inner class Watched(
        private val connection: SQLiteConnection,
    ) : SQLiteConnection by connection {
        private var closed = false

        override fun inTransaction(): Boolean = !closed && connection.inTransaction()

        override fun close() {
            if (!closed) connection.close()
            closed = true
        }

        override fun prepare(sql: String): SQLiteStatement {
            val statement = watched { connection.prepare(sql) }
            if (sql != ROLLBACK) {
                return object : SQLiteStatement by statement {
                    override fun step(): Boolean = watched { statement.step() }
                }
            }
            return object : SQLiteStatement by statement {
                override fun step(): Boolean =
                    try {
                        watched { statement.step() }
                    } catch (e: SQLiteException) {
                        if (!giveUp()) throw e
                        false
                    }

                // After a failed step SQLite gives its error again here, which would undo the above.
                override fun reset() {
                    val failure = runCatching { statement.reset() }
                    if (!closed) failure.getOrThrow()
                }
            }
        }

        /** True when the transaction was still open and the connection is now closed. */
        private fun giveUp(): Boolean {
            val stuck = runCatching { inTransaction() }.getOrDefault(true)
            if (stuck) {
                runCatching { close() }
                health.connectionLost()
            }
            return stuck
        }
    }
}
