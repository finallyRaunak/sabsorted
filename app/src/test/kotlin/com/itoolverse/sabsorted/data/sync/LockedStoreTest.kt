// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val COUNT = 500L
private const val AT = 1_767_225_600_000L

/** As after a restore on a new phone: every note names an id that now holds another message, or none. */
class LockedStoreTest {
    @get:Rule
    val world = SyncWorld()

    private var locked = 0

    private fun countLockedCalls() {
        world.store.onCall = { if (world.lock.isHeld) locked++ }
    }

    private fun message(
        id: Long,
        of: Long,
    ) = storedSms(id = id, address = phoneSender(1), body = "Made-up line $of.", dateMs = AT + of * 1_000)

    private suspend fun restored(oldId: (Long) -> Long): List<Long> {
        val notes = (1L..COUNT).map { world.addNote(message(it, it), oldId(it)) { note -> note.copy(starredAt = it) } }
        (1L..COUNT).forEach { world.store.add(message(it, it)) }
        countLockedCalls()
        assertEquals(WriteResult.WRITTEN, world.writer.write((1L..COUNT).map { message(it, it) }, Origin.IMPORT))
        return notes
    }

    private suspend fun assertEachOnItsMessage(notes: List<Long>) {
        val found =
            world.user
                .dao()
                .notesById(notes)
                .map { it.starredAt to it.providerId }
        assertTrue(found.all { it.first == it.second })
    }

    @Test
    fun `500 notes with renumbered ids are matched with at most the page's own check under the lock`() =
        runBlocking<Unit> {
            val notes = restored { COUNT + 1 - it }

            assertTrue("store calls under the lock: $locked", locked <= 1)
            assertEachOnItsMessage(notes)
        }

    @Test
    fun `500 notes naming ids outside the page are matched without a query under the lock`() =
        runBlocking<Unit> {
            val notes = restored { COUNT + it }

            assertTrue("store calls under the lock: $locked", locked <= 1)
            assertEachOnItsMessage(notes)
        }

    @Test
    fun `an arrival into an archived chat asks the store nothing under the lock`() =
        runBlocking<Unit> {
            val old = (1L..20L).map { message(it, it) }
            old.forEach { world.addNote(it) { note -> note.copy(archivedAt = 1) } }
            old.forEach(world.store::add)
            countLockedCalls()

            world.arrive(message(30, 30))

            assertEquals(0, locked)
            assertEquals(MessagePlace.INBOX, world.rowOf(message(30, 30).ref).placement)
        }
}
