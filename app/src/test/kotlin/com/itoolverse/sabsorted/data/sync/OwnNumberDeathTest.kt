// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

private const val STEPS_AT_LEAST = 3

class OwnNumberDeathTest {
    @get:Rule
    val world = SyncWorld()

    @Test
    fun `a death at each write of a changed number leaves the next start to finish it`() =
        runBlocking<Unit> {
            Interrupted(world).atEveryStep(STEPS_AT_LEAST) { step ->
                world.driver.dieAt = world.driver.steps + step
                val driver = world.driver
                { driver.died }
            }
        }
}
