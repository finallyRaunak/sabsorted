// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What was stored before the own number was known keeps its print, and goes on as the same message.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

private const val ENOUGH_MS = 5_000L

class OwnNumberAfterTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun changed(): Group {
        val group = Group(world)
        group.fill()
        world.reported = OWN_NUMBERS
        assertEquals(PassEnd.CLEAN, world.ownNumbers.run())
        return group
    }

    private fun StoredMessage.changedTo(
        id: Long = ref.id,
        isRead: Boolean = this.isRead,
        dateMs: Long = this.dateMs,
    ) = StoredMessage(
        MessageRef(ref.kind, id),
        box,
        parties,
        body,
        dateMs,
        dateSentMs,
        isRead,
        subId,
        threadId,
        subject,
        parts,
        notice,
    )

    @Test
    fun `a second light pass after a change writes nothing`() =
        runBlocking<Unit> {
            changed()
            world.sync.onStoreChanged()
            val written = mutableListOf<String>()
            // The statements that bound a transaction are counted too, and write nothing.
            world.driver.onStep = { _, sql -> if ("TRANSACTION" !in sql) written += sql.substringBefore(' ') }

            assertEquals(PassEnd.CLEAN, world.sync.onStoreChanged())

            assertEquals(emptyList<String>(), written)
        }

    @Test
    fun `sorting again keeps the print, and the note beside it stays`() =
        runBlocking<Unit> {
            val group = changed()
            val note = world.noteAt(group.binned.ref)
            world.derived.dao().markStale(emptyList(), listOf(group.after))

            assertEquals(PassEnd.CLEAN, world.rebuild.run())

            assertEquals(group.exact(group.binned), world.rowOf(group.binned.ref).exactPrint)
            assertEquals(note, world.noteAt(group.binned.ref))
            assertEquals(MessagePlace.BIN, world.rowOf(group.binned.ref).placement)
        }

    @Test
    fun `an act on a message without a note takes the print of its row`() =
        runBlocking<Unit> {
            val group = changed()

            val acted = world.decisions.moveToBin(listOf(world.handle(group.plain)))
            world.catchUp.run()

            assertEquals(DecisionOutcome.DONE, acted.outcome)
            assertEquals(group.exact(group.plain), world.noteAt(group.plain.ref)?.exactPrint)
            assertEquals(MessagePlace.BIN, world.rowOf(group.plain.ref).placement)
        }

    @Test
    fun `a message read since is written again, once`() =
        runBlocking<Unit> {
            val group = changed()
            world.store.replace(group.binned.ref, group.binned.changedTo(isRead = true))

            val end = withTimeout(ENOUGH_MS) { world.write(group.binned.ref) }

            assertEquals(WriteResult.WRITTEN, end)
            assertEquals(group.exact(group.binned), world.rowOf(group.binned.ref).exactPrint)
            assertEquals(MessagePlace.BIN, world.rowOf(group.binned.ref).placement)
        }

    @Test
    fun `a binned message that is in the store twice is counted twice`() =
        runBlocking<Unit> {
            val group = changed()

            world.arrive(group.binned.changedTo(id = 20))

            assertEquals(2, world.noteAt(group.binned.ref)?.identicalCount)
        }

    @Test
    fun `a copy without its milliseconds gets what may follow, also with an earlier print`() =
        runBlocking<Unit> {
            val message = storedMms(id = 1, parties = Group(world).binned.parties, dateMs = 1_767_225_600_500)
            world.store.add(message)
            world.import.run()
            world.decisions.setStarred(world.handle(message), true)
            world.reported = OWN_NUMBERS
            world.ownNumbers.run()
            world.store.remove(message.ref)
            val copy = message.changedTo(id = 30, dateMs = 1_767_225_600_000)

            world.arrive(copy)

            assertNotNull(world.noteAt(copy.ref)?.starredAt)
        }
}
