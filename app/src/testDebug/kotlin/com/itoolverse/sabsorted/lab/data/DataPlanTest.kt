// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab.data

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.sync.SyncWorld
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val NOW = 1_767_225_600_000L

class DataPlanTest {
    @get:Rule
    val syncWorld = SyncWorld()

    private fun plan(seed: Long) = fillPlan(5_000, 50, big = true, seed = seed, nowMs = NOW).toList()

    private fun List<Filled>.shape() = map { listOf(it.address, it.body, it.dateMs, it.isPicture, it.alsoTo) }

    @Test
    fun `a fill has its picture messages and its large chat, and no two dates alike`() {
        val plan = plan(3)

        assertEquals(5_000, plan.size)
        assertEquals(100, plan.count { it.isPicture })
        assertEquals(20, plan.count { it.alsoTo != null })
        assertTrue(plan.count { it.address.endsWith(BIG_CHAT_NUMBER.toString()) } >= BIG_CHAT)
        assertEquals(5_000, plan.map { it.dateMs }.toSet().size)
        assertTrue(plan.any { RULE_WORD in it.body })
    }

    @Test
    fun `the seed alone decides what is filled`() {
        assertEquals(plan(3).shape(), plan(3).shape())
        assertNotEquals(plan(3).shape(), plan(4).shape())
    }

    @Test
    fun `the seed chooses the messages of the decisions, each with a sender of its own`() =
        runBlocking {
            val world = CheckWorld(syncWorld)
            fillPlan(300, 0, big = false, seed = 1, nowMs = NOW).forEachIndexed { index, filled ->
                syncWorld.store.add(storedSms(index + 1L, filled.address, filled.body, filled.dateMs))
            }
            syncWorld.import.run()
            val rows = syncWorld.rows()

            val chosen = choose(rows, 7)

            assertEquals(chosen.refs, choose(rows.reversed(), 7).refs)
            assertNotEquals(chosen.refs, choose(rows, 8).refs)
            assertEquals(
                Choice.entries.size,
                chosen.picks.values
                    .map { it.senderKey }
                    .toSet()
                    .size,
            )
            assertTrue(chosen.picks.values.none { it.codeProtected })
            assertTrue(world.check().fits)
        }
}
