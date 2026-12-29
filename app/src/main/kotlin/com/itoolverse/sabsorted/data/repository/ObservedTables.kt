// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The tables that a list is made from.

package com.itoolverse.sabsorted.data.repository

import androidx.room3.RoomDatabase
import com.itoolverse.sabsorted.data.db.DatabaseAccess
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private const val ROWS = "message"
private val DECISIONS = arrayOf("message_decision", "chat_decision", "sender_rule", "sender_correction", "spam_rule")

/**
 * Each emits after its tables were written, also in a database that replaced the one before, and when there is
 * none any more.
 */
@Suppress("SpreadOperator") // A handful of names, once for each database that is opened.
fun observedTables(databases: DatabaseAccess): List<Flow<Any?>> =
    listOf(
        databases.observeDerived { it.writes(ROWS) },
        databases.observeUser { it.writes(*DECISIONS) },
    )

// A new object each time: two writes of the same tables are two changes.
@Suppress("SpreadOperator") // As above.
private fun RoomDatabase.writes(vararg tables: String): Flow<Any> =
    invalidationTracker.createFlow(*tables).map { Any() }
