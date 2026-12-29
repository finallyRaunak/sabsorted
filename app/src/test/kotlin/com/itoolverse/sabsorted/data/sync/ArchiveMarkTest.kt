// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Which archive marks an arrival clears (BIN-1).

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val YEAR_MS = 31_536_000_000L

class ArchiveMarkTest {
    @get:Rule
    val world = SyncWorld()

    private fun message(
        id: Long,
        dateMs: Long = world.phone.now + id,
    ) = storedSms(id = id, body = "Made-up line $id.", dateMs = dateMs)

    @Test
    fun `a mark made while the clock was far ahead holds nothing back`() =
        runBlocking<Unit> {
            val now = world.phone.now
            val first = message(1, now - 1)
            world.arrive(first)
            world.phone.now = now + YEAR_MS
            world.decisions.setArchived(world.rowOf(first.ref).chatKey, true)
            world.catchUp.run()
            world.phone.now = now + 10

            world.arrive(message(2))

            assertNull(world.noteAt(first.ref)?.archivedAt)
        }

    @Test
    fun `a chat archived again while its marks are looked up stays archived as a whole`() =
        runBlocking<Unit> {
            val first = message(1, world.phone.now - 2)
            val second = message(2, world.phone.now - 1)
            world.arrive(first)
            val chat = world.rowOf(first.ref).chatKey
            world.decisions.setArchived(chat, true)
            world.catchUp.run()
            // Found late, so it has a row and no mark.
            world.store.add(second)
            world.writer.write(listOf(second), Origin.IMPORT)
            // Archived and with no row, so that the store is asked about it while the marks are looked up.
            val unwritten = message(3, world.phone.now - 3)
            world.store.add(unwritten)
            world.addNote(unwritten) { it.copy(archivedAt = world.phone.now) }
            val arrivedMs = world.phone.now + 1
            world.phone.now += 2
            var again = true
            world.store.onCall = {
                if (again) {
                    again = false
                    runBlocking { world.decisions.setArchived(chat, true) }
                }
            }

            world.decisions.unarchive(chat, arrivedMs)

            assertNotNull(world.noteAt(first.ref)?.archivedAt)
            assertNotNull(world.noteAt(second.ref)?.archivedAt)
            assertEquals(false, again)
        }
}
