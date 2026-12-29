// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A query collected for as long as it is wanted, across replacements of its database.

package com.itoolverse.sabsorted.data.db

import androidx.room3.RoomDatabase
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Sessions ended without one answer, after which only another caller's success is worth a new try. Opening and
 * dropping do not count then: two observers whose queries meet damage would wake each other with them.
 */
private const val MOST_FRUITLESS = 2

internal fun <D : RoomDatabase, T> KeptDatabase<D>.observe(query: (D) -> Flow<T>): Flow<T?> =
    channelFlow {
        var fruitless = 0
        while (true) {
            // Read before the try, so that a change during it is not missed.
            val seen = changes.value
            val seenUsed = used.value
            var held = false
            var answered = false
            holding { opened ->
                held = true
                coroutineScope {
                    val answers =
                        launch {
                            query(opened.database).collect {
                                answered = true
                                send(it)
                            }
                        }
                    opened.health.awaitSpent()
                    answers.cancel()
                }
            }
            send(null)
            if (held) fruitless = if (answered) 0 else fruitless + 1
            val byChange = fruitless < MOST_FRUITLESS
            combine(changes, used) { now, nowUsed -> (byChange && now != seen) || nowUsed != seenUsed }
                .first { it }
        }
    }.distinctUntilChanged()
