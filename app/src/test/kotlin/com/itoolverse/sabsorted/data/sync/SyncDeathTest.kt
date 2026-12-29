// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

private const val STEPS_AT_LEAST = 15

private fun sms(
    id: Long,
    body: String = "Made-up line $id.",
    dateMs: Long = MADE_UP_TIME + id,
) = storedSms(id = id, body = body, dateMs = dateMs)

private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

class SyncDeathTest {
    @get:Rule
    val world = SyncWorld()

    @Test
    fun `a death at each step of a pass leaves the next one to finish it`() =
        runBlocking<Unit> {
            (1L..4L).forEach { world.store.add(sms(it)) }
            world.import.run()
            world.addNote(sms(1)) { it.copy(starredAt = 1) }
            world.addNote(sms(2)) { it.copy(starredAt = 2, binAt = 2, identicalCount = 1) }
            world.addNote(sms(3)) { it.copy(starredAt = 3) }
            world.catchUp.run()
            // Removed, moved to a new id, used again, and new.
            world.store.remove(ref(1))
            world.store.remove(ref(2))
            world.store.add(sms(2).let { storedSms(id = 7, body = it.body, dateMs = it.dateMs) })
            world.store.replace(ref(3), sms(3, body = "Made-up other.", dateMs = MADE_UP_TIME + 9_000))
            world.store.add(sms(8))
            world.keep("before")
            var step = 1
            var isCut = true
            while (isCut) {
                world.back("before")
                world.driver.dieAt = world.driver.steps + step
                world.pass.run()
                isCut = world.driver.died
                world.restart()
                val end = world.pass.run()
                check(end == PassEnd.CLEAN) { "step $step ended $end" }
                world.assertInStep("step $step", setOf(1L, 2L, 3L))
                world.assertNothingLeft("step $step")
                step++
            }
            check(step > STEPS_AT_LEAST) { "too few steps: $step" }
        }
}
