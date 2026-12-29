// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.parser.RULE_VERSION
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private val FIRST = MessageRef(MessageKind.SMS, 1)

class StaleMarkTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun markStale() = world.derived.dao().markStale(listOf("made-up sender"))

    @Test
    fun `a stale row marked again while it is sorted stays stale`() =
        runBlocking<Unit> {
            val message = storedSms()
            world.arrive(message)
            val key = checkNotNull(world.rowOf(FIRST).senderKey)
            world.derived.dao().markStale(listOf(key))
            world.beforeSort = { world.derived.dao().markStale(listOf(key)) }

            world.write(FIRST)

            assertEquals(0, world.rowOf(FIRST).ruleVersion)
        }

    @Test
    fun `a message with no row yet is written stale when a mark comes while it is sorted`() =
        runBlocking<Unit> {
            world.beforeSort = { markStale() }

            world.arrive(storedSms())

            assertEquals(0, world.rowOf(FIRST).ruleVersion)
        }

    @Test
    fun `it is sorted again later and then stays current`() =
        runBlocking<Unit> {
            world.beforeSort = { markStale() }
            world.arrive(storedSms())
            world.beforeSort = {}

            world.write(FIRST)
            world.write(FIRST)

            assertEquals(RULE_VERSION, world.rowOf(FIRST).ruleVersion)
            assertEquals(2, world.sorted)
        }
}
