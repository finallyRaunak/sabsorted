// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private const val CORRUPT = 11
private const val BUSY = 5

/** Counts the statements stepped on each database file, and fails those a test asks it to. */
class FaultyDriver(
    private val inner: SQLiteDriver = GuardedDriver(BundledSQLiteDriver()),
) : SQLiteDriver {
    private val steps = ConcurrentHashMap<String, Int>()
    private val damageAt = ConcurrentHashMap<String, Int>()
    private val busy: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun stepsOf(file: String) = steps[file] ?: 0

    /** The statement [later] steps from now on [file] meets damage, once. */
    fun damage(
        file: String,
        later: Int = 1,
    ) {
        damageAt[file] = stepsOf(file) + later
    }

    /** True while a damage that was asked for has not been met. */
    fun isWaiting(file: String) = damageAt.containsKey(file)

    /** Every statement on [file] fails as on a locked file, until [free]. */
    fun hold(file: String) {
        busy += file
    }

    fun free(file: String) {
        busy -= file
        damageAt -= file
    }

    override fun open(fileName: String): SQLiteConnection {
        val name = File(fileName).name
        val connection = inner.open(fileName)
        return object : SQLiteConnection by connection {
            override fun prepare(sql: String): SQLiteStatement {
                // SQLite undoes a transaction without a lock. Room keeps a connection whose rollback fails for good.
                if (sql.startsWith("ROLLBACK")) return connection.prepare(sql)
                if (name in busy) throw sqliteError(BUSY)
                val statement = connection.prepare(sql)
                return object : SQLiteStatement by statement {
                    override fun step(): Boolean {
                        meet(name)
                        return statement.step()
                    }
                }
            }
        }
    }

    // What Room runs on its own thread, at no set moment, is not counted.
    private fun meet(name: String) {
        if (name in busy) throw sqliteError(BUSY)
        if (Thread.currentThread().name.contains("Room Invalidation")) return
        val step = steps.merge(name, 1, Int::plus)
        if (damageAt.remove(name, step)) throw sqliteError(CORRUPT)
    }
}
