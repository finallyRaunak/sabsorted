// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class ArrivalDeathTest {
    @get:Rule
    val world = SyncWorld()

    @Test
    fun `a death at any step of an arrival into an archived chat never leaves the chat split`() =
        runBlocking<Unit> {
            val first = storedSms(id = 1)
            val later = storedSms(id = 2, body = "A later made-up line.", dateMs = world.phone.now + 1)
            world.arrive(first)
            world.decisions.setArchived(world.rowOf(first.ref).chatKey, true)
            world.catchUp.run()
            world.store.add(later)
            world.keep("start")

            var step = 1
            do {
                world.back("start")
                world.driver.dieAt = step
                runCatching { world.writer.write(listOf(later), Origin.NEW) }
                val died = world.driver.died
                world.restart()
                // What a new start does: it catches up, and writes a message that has no row.
                world.catchUp.run()
                if (world.rows().none { it.providerId == later.ref.id }) {
                    assertEquals("step $step", WriteResult.WRITTEN, world.writer.write(listOf(later), Origin.NEW))
                }
                assertEquals("step $step", listOf(1L, 2L), world.rows().map { it.providerId }.sorted())
                assertNull("step $step", world.noteAt(first.ref)?.archivedAt)
                assertEquals("step $step", MessagePlace.INBOX, world.rowOf(first.ref).placement)
                step++
            } while (died)
            check(step > MANY_STEPS) { "too few steps: $step" }
        }

    private companion object {
        const val MANY_STEPS = 10
    }
}
