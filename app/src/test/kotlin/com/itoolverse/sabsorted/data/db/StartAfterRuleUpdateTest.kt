// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.parser.RULE_VERSION
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class StartAfterRuleUpdateTest {
    @get:Rule
    val world = KeeperWorld()

    @Test
    fun `newer rules - a start sorts again and moves nothing`() =
        runBlocking<Unit> {
            val phone = DecidedPhone(world)
            phone.fill()
            // As after an update of the app: every row is of an older version.
            val chats = world.rows().map { it.chatKey }.distinct()
            world.keeper.derived { it.dao().markStale(emptyList(), chats) }
            var sorted = 0
            world.beforeSort = { sorted++ }

            phone.start()

            assertEquals(world.rows().size, sorted)
            assertEquals(listOf(RULE_VERSION), world.rows().map { it.ruleVersion }.distinct())
            phone.assertAsBefore()
            phone.assertUndoStillWorks()
        }
}
