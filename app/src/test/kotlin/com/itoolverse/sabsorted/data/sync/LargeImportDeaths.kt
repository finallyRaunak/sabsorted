// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The statements inside one transaction are alike to a death: none of them is saved. So of each run of writes
// only the first and the last are tried, and every begin and end. The small import tries them all.

package com.itoolverse.sabsorted.data.sync

private const val MESSAGES = 1_203L

private fun boundaries(statements: List<String>): List<Int> {
    fun isMark(at: Int) =
        statements.getOrNull(at)?.trimStart()?.let { sql ->
            listOf("BEGIN", "END", "COMMIT").any { sql.startsWith(it, ignoreCase = true) }
        } != false
    return statements.indices.filter { isMark(it) || isMark(it - 1) || isMark(it + 1) }.map { it + 1 }
}

/** Every second one of those steps, from [first] on, so that two classes share them. */
internal suspend fun dieAtEverySecondBoundary(
    world: SyncWorld,
    first: Int,
) {
    val case = ImportCase(world, MESSAGES)
    case.prepare()
    val steps = boundaries(case.statements())
    check(steps.isNotEmpty())
    steps.filterIndexed { index, _ -> index % 2 == first }.forEach { case.dieAt(it) }
}
