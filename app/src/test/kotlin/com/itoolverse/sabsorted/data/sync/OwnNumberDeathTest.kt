// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

private const val STEPS_AT_LEAST = 10

class OwnNumberDeathTest {
    @get:Rule
    val world = SyncWorld()

    @Test
    fun `a death at each step of a changed number leaves the next run to finish it`() =
        runBlocking<Unit> {
            val group = Group(world)
            group.fill()
            world.reported = OWN_NUMBERS
            world.keep("before")
            var step = 1
            var isCut = true
            while (isCut) {
                world.back("before")
                world.phoneState.forgetOwnNumbers()
                world.driver.dieAt = world.driver.steps + step
                world.ownNumbers.run()
                isCut = world.driver.died
                world.restart()
                // Another writer may catch up before the next run comes to the numbers.
                world.catchUp.run()
                check(world.ownNumbers.run() == PassEnd.CLEAN) { "step $step" }
                world.catchUp.run()
                group.assertFollowed("step $step")
                step++
            }
            check(step > STEPS_AT_LEAST) { "too few steps: $step" }
        }
}
