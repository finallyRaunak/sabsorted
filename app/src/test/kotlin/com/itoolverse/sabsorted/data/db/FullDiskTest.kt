// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Full storage at any one statement is not damage: nothing is moved, and the same keeper goes on working.

package com.itoolverse.sabsorted.data.db

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val MOST_STEPS = 1_000
private const val TOO_LONG_MS = 5_000L

class FullDiskTest {
    @get:Rule val app = KeeperFixture(flush = false)

    private fun atEveryStatement(prepare: () -> Unit) {
        app.clear()
        prepare()
        val state = app.phone.state.value
        val start = app.saved()
        for (n in 1..MOST_STEPS) {
            app.restore(start)
            app.phone.state.value = state
            val steps = Steps(n)
            val keeper = app.start(driver = MortalDriver(steps, once = true))
            val name = "full storage at statement $n"

            runBlocking {
                withTimeout(TOO_LONG_MS) {
                    keeper.derived { it.dao().count() }
                    assertNotNull(name, keeper.user { it.dao().info() } ?: keeper.user { it.dao().info() })
                    assertEquals(name, 0, keeper.derived { it.dao().count() } ?: keeper.derived { it.dao().count() })
                }
            }

            assertEquals(name, emptyList<Any>(), app.setAside())
            assertNull(name, app.phone.state.value.userDataSetAsideAt)
            if (!steps.dead) return
        }
        error("the work never ends")
    }

    @Test
    fun onTheFirstStart() = atEveryStatement {}

    @Test
    fun onALaterStart() =
        atEveryStatement {
            app.fill()
            runBlocking { app.start().derived { it.dao().count() } }
        }
}
