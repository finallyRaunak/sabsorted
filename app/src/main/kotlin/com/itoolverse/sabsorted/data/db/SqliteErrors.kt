// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Which failures mean that a database file is damaged, and which say nothing about what it holds.

package com.itoolverse.sabsorted.data.db

import androidx.sqlite.SQLiteException
import java.io.IOException

private val ERROR_CODE = Regex("""Error code: (\d+)""")

/** The low byte of an extended code is the code itself. */
private const val PRIMARY = 0xFF

private const val BUSY = 5
private const val LOCKED = 6
private const val NO_MEMORY = 7
private const val READ_ONLY = 8
private const val IO_ERROR = 10
private const val CORRUPT = 11
private const val FULL = 13
private const val CANNOT_OPEN = 14
private const val NOT_A_DATABASE = 26

/** DATA-39. */
private val DAMAGE = setOf(CORRUPT, NOT_A_DATABASE)

private val NOT_NOW = setOf(BUSY, LOCKED, NO_MEMORY, READ_ONLY, IO_ERROR, FULL, CANNOT_OPEN)

/** The code alone is read: the message could quote content. */
private fun codes(error: Throwable): Sequence<Int> =
    generateSequence(error) { it.cause }
        .filterIsInstance<SQLiteException>()
        .mapNotNull { ERROR_CODE.find(it.message.orEmpty()) }
        .map { it.groupValues[1].toInt() and PRIMARY }

/** The file may be fine: try again later. */
internal fun isNotNow(error: Throwable) =
    codes(error).any { it in NOT_NOW } || generateSequence(error) { it.cause }.any { it is IOException }

internal fun isDamageCode(code: Int) = code and PRIMARY in DAMAGE

/** Damage, and nothing beside it that could have made SQLite think so. */
internal fun isDamage(error: Throwable) = codes(error).any { it in DAMAGE } && !isNotNow(error)
