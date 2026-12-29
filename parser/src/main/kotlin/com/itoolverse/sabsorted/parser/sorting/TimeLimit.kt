// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.parser.sorting

// RULE-54.
private const val LIMIT_NANOS = 200_000_000L

/** Holds no message text, like everything thrown while sorting. */
internal class OutOfTime : RuntimeException()

/** Looks at the clock after each finder, so that no thread is needed to stop a slow message. */
internal class TimeLimit(
    private val nanoTime: () -> Long,
) {
    private val start = nanoTime()

    fun <T> step(find: () -> T): T {
        val found = find()
        if (nanoTime() - start > LIMIT_NANOS) throw OutOfTime()
        return found
    }
}
