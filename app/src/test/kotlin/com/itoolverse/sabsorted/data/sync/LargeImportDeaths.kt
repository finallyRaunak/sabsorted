// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// The statements inside one transaction are alike to a death: none of them is saved. So of each run of writes
// only the first and the last are tried, and every begin and end. The small import tries them all.

package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

private const val MESSAGES = 1_203L

private fun boundaries(statements: List<String>): List<Int> {
    fun isMark(at: Int) =
        statements.getOrNull(at)?.trimStart()?.let { sql ->
            listOf("BEGIN", "END", "COMMIT").any { sql.startsWith(it, ignoreCase = true) }
        } != false
    return statements.indices.filter { isMark(it) || isMark(it - 1) || isMark(it + 1) }.map { it + 1 }
}

private const val SHARES = 4

/** Every [SHARES]th of those steps, from [share] on, so that the classes below stay quick and miss none. */
internal suspend fun dieAtShareOfBoundaries(
    world: SyncWorld,
    share: Int,
) {
    val case = ImportCase(world, MESSAGES)
    case.prepare()
    val steps = boundaries(case.statements())
    check(steps.size >= SHARES)
    val tried = steps.filterIndexed { index, _ -> index % SHARES == share }
    tried.forEach { case.dieAt(it) }
}

abstract class LargeImportDeathsAt(
    private val share: Int,
) {
    @get:Rule
    val world = SyncWorld()

    @Test
    fun `a death at each transaction boundary of its share of a 1,203 message import loses and doubles nothing`() =
        runBlocking<Unit> { dieAtShareOfBoundaries(world, share) }
}

class LargeImportDeathTest : LargeImportDeathsAt(share = 0)

class LargeImportDeathSecondTest : LargeImportDeathsAt(share = 1)

class LargeImportDeathThirdTest : LargeImportDeathsAt(share = 2)

class LargeImportDeathFourthTest : LargeImportDeathsAt(share = 3)
