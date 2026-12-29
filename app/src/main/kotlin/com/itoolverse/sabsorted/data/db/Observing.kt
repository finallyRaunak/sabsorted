// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A query collected for as long as it is wanted, across replacements of its database.

package com.itoolverse.sabsorted.data.db

import androidx.room3.RoomDatabase
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Sessions ended without one answer, after which only another caller's success is worth a new try. */
private const val MOST_FRUITLESS = 2

internal fun <D : RoomDatabase, T> KeptDatabase<D>.observe(query: (D) -> Flow<T>): Flow<T?> =
    channelFlow {
        var fruitless = 0
        while (true) {
            // Read before the try, so that a change during it is not missed.
            var seen = changes.value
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
            // A query that meets damage in every new file must not go on making them.
            if (fruitless >= MOST_FRUITLESS) seen = changes.value
            changes.first { it != seen }
        }
    }.distinctUntilChanged()
