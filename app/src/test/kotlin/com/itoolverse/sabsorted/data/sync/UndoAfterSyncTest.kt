// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Undo of an act on the recycle bin, after the app caught up with changes made to the store meanwhile.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.Decided
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.Undo
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class UndoAfterSyncTest {
    @get:Rule
    val world = SyncWorld()

    // Equal messages: the same sender, text and time.
    private fun twin(id: Long) = storedSms(id = id)

    private suspend fun done(act: Decided): Undo? {
        assertEquals(DecisionOutcome.DONE, act.outcome)
        world.catchUp.run()
        return act.undo
    }

    private suspend fun undo(undo: Undo?) {
        world.decisions.undo(checkNotNull(undo))
        world.catchUp.run()
    }

    private suspend fun imported() {
        world.store.add(twin(1))
        world.import.run()
    }

    private suspend fun bin() = done(world.decisions.moveToBin(listOf(world.handle(twin(1)))))

    private suspend fun takeOut() = done(world.decisions.takeOutOfBin(listOf(world.handle(twin(1)))))

    private suspend fun add(id: Long) {
        world.store.add(twin(id))
        assertEquals(PassEnd.CLEAN, world.sync.onStoreChanged())
    }

    private suspend fun remove(id: Long) {
        world.store.remove(twin(id).ref)
        assertEquals(PassEnd.CLEAN, world.sync.onStoreChanged())
    }

    private suspend fun placeOf(id: Long) = world.rowOf(twin(id).ref).placement

    @Test
    fun `a bin entry put back by Undo counts a copy that came meanwhile, and never moves to it`() =
        runBlocking<Unit> {
            imported()
            bin()
            val out = takeOut()
            add(2)

            undo(out)

            assertEquals(MessagePlace.BIN, placeOf(1))
            assertEquals(2, world.noteAt(twin(1).ref)?.identicalCount)
            remove(1)
            assertEquals(MessagePlace.INBOX, placeOf(2))
        }

    @Test
    fun `a bin entry put back by Undo while the store does not answer never moves to a copy`() =
        runBlocking<Unit> {
            imported()
            bin()
            val out = takeOut()
            world.store.onCall = { if (it == "readAt") world.store.failNext = 1 }

            undo(out)

            world.store.onCall = {}
            assertEquals(MessagePlace.BIN, placeOf(1))
            assertNull(world.noteAt(twin(1).ref)?.identicalCount)
            world.store.add(twin(2))
            remove(1)
            assertEquals(MessagePlace.INBOX, placeOf(2))
        }

    @Test
    fun `Undo of a move to the bin works after the entry moved to a new id`() =
        runBlocking<Unit> {
            imported()
            val binned = bin()
            remove(1)
            world.phone.now += 60_000
            add(7)
            assertEquals(MessagePlace.BIN, placeOf(7))

            undo(binned)

            assertEquals(MessagePlace.INBOX, placeOf(7))
        }

    @Test
    fun `Undo of a move to the bin works after a copy was counted`() =
        runBlocking<Unit> {
            imported()
            val binned = bin()
            add(2)

            undo(binned)

            assertEquals(listOf(MessagePlace.INBOX, MessagePlace.INBOX), listOf(placeOf(1), placeOf(2)))
        }

    @Test
    fun `Undo of a move to the bin leaves a later act on the bin alone`() =
        runBlocking<Unit> {
            imported()
            val binned = bin()
            takeOut()
            bin()

            undo(binned)

            assertEquals(MessagePlace.BIN, placeOf(1))
        }
}
