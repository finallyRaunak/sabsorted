// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val STEPS_AT_LEAST = 25

class DataStartupDeathTest {
    @get:Rule
    val world = SyncWorld()

    private fun sms(id: Long) =
        storedSms(id = id, address = phoneSender(id.toInt()), dateMs = MADE_UP_TIME + id * 1_000)

    @Test
    fun `a death at each step of a start leaves the next one to finish it`() =
        runBlocking<Unit> {
            val group = Group(world)
            group.fill()
            listOf(sms(11), sms(12)).forEach { world.store.add(it) }
            world.sync.onStoreChanged()
            // Due: a changed own number, a decision, stale rows, a removed and a new message.
            world.reported = OWN_NUMBERS
            val blocked = checkNotNull(world.rowOf(sms(11).ref).senderKey)
            world.decisions.setOnList(blocked, SenderList.BLOCKED, true)
            world.derived.dao().markStale(listOf(blocked))
            world.store.remove(sms(12).ref)
            world.store.add(sms(13))
            world.keep("before")
            var step = 1
            var isCut = true
            while (isCut) {
                world.back("before")
                world.phoneState.forgetOwnNumbers()
                world.driver.dieAt = world.driver.steps + step
                world.startup.run()
                isCut = world.driver.died
                world.restart()
                assertEquals("step $step", emptySet<StartStep>(), world.startup.run().failed)
                group.assertFollowed("step $step")
                assertDone("step $step", sms(11).ref, sms(13).ref)
                step++
            }
            check(step > STEPS_AT_LEAST) { "too few steps: $step" }
        }

    private suspend fun assertDone(
        case: String,
        blocked: MessageRef,
        arrived: MessageRef,
    ) {
        val rows = world.rows()
        assertEquals(case, listOf(1L, 2L, 3L, 4L, 11L, 13L), rows.map { it.providerId }.sorted())
        assertEquals(case, List(rows.size) { RULE_VERSION }, rows.map { it.ruleVersion })
        assertEquals(case, MessagePlace.BLOCKED, world.rowOf(blocked).placement)
        assertEquals(case, MessagePlace.INBOX, world.rowOf(arrived).placement)
        assertNull(case, world.derived.dao().state(SyncKey.INDEX_CLEANUP_DUE))
    }
}
