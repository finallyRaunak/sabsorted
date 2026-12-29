// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class ImportDeathTest {
    @get:Rule
    val world = SyncWorld(pageSize = 3)

    @Test
    fun `a death at every single step of a small import leaves nothing out and nothing twice`() =
        runBlocking<Unit> {
            val case = ImportCase(world, count = 8)
            case.prepare()
            val steps = case.statements().size
            check(steps > 0)

            (1..steps).forEach { case.dieAt(it) }
        }
}
