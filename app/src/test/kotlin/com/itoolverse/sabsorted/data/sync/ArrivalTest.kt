// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.StoredMessage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class ArrivalTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun archivedChat(): StoredMessage {
        val first = storedSms(id = 1)
        world.arrive(first)
        world.decisions.setArchived(world.rowOf(first.ref).chatKey, true)
        world.catchUp.run()
        return first
    }

    private fun later(
        id: Long = 2,
        box: MessageBox = MessageBox.INBOX,
    ) = storedSms(id = id, body = "A later made-up line.", dateMs = 2_000_000_000_000 + id, box = box)

    private suspend fun isArchived(message: StoredMessage) = world.noteAt(message.ref)?.archivedAt != null

    @Test
    fun `a received message brings an archived chat back, rows and all`() =
        runBlocking<Unit> {
            val first = archivedChat()

            world.arrive(later())

            assertEquals(false, isArchived(first))
            assertEquals("INBOX", world.rowOf(first.ref).placement.name)
        }

    @Test
    fun `a sent message brings it back too, a draft does not`() =
        runBlocking<Unit> {
            val first = archivedChat()
            world.arrive(later(box = MessageBox.DRAFT))
            assertEquals(true, isArchived(first))

            world.arrive(later(id = 3, box = MessageBox.SENT))
            assertEquals(false, isArchived(first))
        }

    @Test
    fun `an import and a rebuild bring nothing back`() =
        runBlocking<Unit> {
            val first = archivedChat()
            val old = later()
            world.store.add(old)

            world.write(old.ref, origin = Origin.IMPORT)
            world.write(old.ref, origin = Origin.REBUILD)

            assertEquals(true, isArchived(first))
        }

    @Test
    fun `a message archived since it arrived does not undo that when written again`() =
        runBlocking<Unit> {
            val first = archivedChat()
            world.arrive(later())
            world.phone.now = later().dateMs + 1
            world.decisions.setArchived(world.rowOf(first.ref).chatKey, true)

            world.write(later().ref, origin = Origin.NEW)

            assertNotNull(world.noteAt(first.ref)?.archivedAt)
        }

    @Test
    fun `a message found late that is older than the archive mark brings nothing back`() =
        runBlocking<Unit> {
            val first = archivedChat()
            val late = storedSms(id = 2, body = "A late made-up line.", dateMs = world.phone.now - 1)

            world.arrive(late)

            assertEquals(true, isArchived(first))
        }

    @Test
    fun `when the store does not say for a note, the page is to be written again`() =
        runBlocking<Unit> {
            val first = archivedChat()
            // Without its row the store is asked which chat the note is of.
            world.derived.dao().deleteRows(listOf(world.rowOf(first.ref).rowId))
            val new = later()
            world.store.add(new)
            val arriving = world.stored(new.ref)
            world.store.onCall = { method -> if (method == "read") world.store.failNext = 1 }

            assertEquals(WriteResult.UNARCHIVE_PENDING, world.writer.write(arriving, Origin.NEW))
            assertNotNull(world.rowOf(new.ref))
            world.store.onCall = {}
            assertEquals(WriteResult.WRITTEN, world.write(new.ref, origin = Origin.NEW))
            assertNull(world.noteAt(first.ref)?.archivedAt)
        }
}
