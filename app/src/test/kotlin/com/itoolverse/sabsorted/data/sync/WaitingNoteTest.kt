// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// An older note that waits, and a newer one made while a part of the message could not be read.

package com.itoolverse.sabsorted.data.sync

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.repository.ListWorld
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.StoredSearchRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private enum class Act { BIN, STAR }

class WaitingNoteTest {
    @get:Rule
    val world = SyncWorld()

    private val lists by lazy { ListWorld(world) }

    private suspend fun act(
        act: Act,
        message: StoredMessage,
    ) {
        val result =
            when (act) {
                Act.BIN -> world.decisions.moveToBin(listOf(world.handle(message)))
                Act.STAR -> world.decisions.setStarred(world.handle(message), true)
            }
        check(result.outcome == DecisionOutcome.DONE)
    }

    // Noted while readable, then again while a part could not be read: the first note waits.
    private suspend fun twice(
        older: Act,
        newer: Act,
    ) {
        world.store.add(READ)
        world.import.run()
        act(older, READ)
        world.catchUp.run()
        world.store.replace(READ.ref, UNREAD)
        world.pass.run()
        act(newer, UNREAD)
        world.catchUp.run()
    }

    // [newer] is null when nothing can be told of the message, and then neither note applies.
    private suspend fun assertHolds(
        newer: Act?,
        moment: String,
    ) {
        val isBinned = newer == Act.BIN
        val shown = if (isBinned) emptyList<Long>() else listOf(1L)
        assertEquals("$moment: inbox", shown, lists.chats(MessagePlace.INBOX))
        assertEquals("$moment: bin", listOf(1L) - shown.toSet(), lists.chats(MessagePlace.BIN))
        assertEquals("$moment: starred", if (newer == Act.STAR) shown else emptyList(), lists.starred())
    }

    // The newer note is the one at the message, and the older one is as it was, at none.
    private suspend fun assertNotes(
        newer: Act,
        moment: String,
    ) {
        val notes = world.allNotes()
        assertEquals("$moment: notes", 2, notes.size)
        val linked = notes.single { it.providerId == 1L }
        assertEquals("$moment: linked", newer == Act.BIN, linked.binAt != null)
        assertEquals("$moment: linked", newer == Act.STAR, linked.starredAt != null)
        val waiting = notes.single { it.providerId == null }
        assertEquals("$moment: waiting", newer == Act.STAR, waiting.binAt != null)
        assertEquals("$moment: waiting", newer == Act.BIN, waiting.starredAt != null)
    }

    private fun bothOrders(work: suspend (older: Act, newer: Act) -> Unit) =
        runBlocking<Unit> {
            work(Act.BIN, Act.STAR)
            world.reset()
            work(Act.STAR, Act.BIN)
        }

    @Test
    fun `the newest decision holds while unreadable and when readable again`() =
        bothOrders { older, newer ->
            twice(older, newer)
            var wasRead = false
            for (now in listOf(UNREAD, READ, UNREAD, READ)) {
                val moment = "$newer, ${if (now === READ) "readable" else "unreadable"}"
                world.store.replace(READ.ref, now)
                // Once the newer note has the print of the whole message, a part lost again cannot be checked.
                val applies = newer.takeUnless { now === UNREAD && wasRead }
                wasRead = wasRead || now === READ
                assertHolds(applies, "$moment, before the pass")
                assertEquals(PassEnd.CLEAN, world.pass.run())
                assertHolds(applies, "$moment, after the pass")
                world.writer.write(listOf(now), Origin.NEW)
                assertHolds(applies, "$moment, after the writer")
                assertNotes(newer, moment)
            }
            world.assertNothingLeft("$newer")
        }

    @Test
    fun `of two waiting notes the newest decision holds when the message comes back under another id`() =
        bothOrders { older, newer ->
            twice(older, newer)
            world.store.replace(READ.ref, READ)
            world.pass.run()
            world.store.remove(READ.ref)
            world.pass.run()
            val back = picture("made-up-hash", id = 2)
            world.store.add(back)

            assertEquals(PassEnd.CLEAN, world.sync.onStoreChanged())

            val isBinned = newer == Act.BIN
            assertEquals("$newer: bin", if (isBinned) listOf(2L) else emptyList(), lists.chats(MessagePlace.BIN))
            assertEquals("$newer: starred", if (isBinned) emptyList() else listOf(2L), lists.starred())
        }

    @Test
    fun `a death at each step of the match leaves the newest decision in force`() =
        bothOrders { older, newer ->
            twice(older, newer)
            world.store.replace(READ.ref, READ)
            world.keep("before")
            var step = 1
            var isCut = true
            while (isCut) {
                world.back("before")
                world.driver.dieAt = world.driver.steps + step
                world.pass.run()
                isCut = world.driver.died
                world.restart()
                val moment = "$newer, step $step"
                assertHolds(newer, "$moment, after the death")
                assertEquals(PassEnd.CLEAN, world.pass.run())
                assertHolds(newer, "$moment, finished")
                assertNotes(newer, moment)
                step++
            }
        }

    @Test
    fun `a binned twin counts the other once both can be read, so the note never moves to it`() =
        runBlocking<Unit> {
            fun twin(
                id: Long,
                hash: String?,
            ) = storedMms(id = id, parts = listOf(filePart(0, hash, byteLength = if (hash == null) 0 else 100)))
            world.store.add(twin(1, null))
            world.store.add(twin(2, null))
            world.import.run()
            act(Act.BIN, twin(1, null))
            world.catchUp.run()
            world.store.replace(twin(1, null).ref, twin(1, "made-up-hash"))
            world.store.replace(twin(2, null).ref, twin(2, "made-up-hash"))
            world.pass.run()

            assertEquals(2, checkNotNull(world.noteAt(twin(1, null).ref)).identicalCount)
            world.store.remove(twin(1, null).ref)
            world.pass.run()

            assertEquals(MessagePlace.INBOX, world.rowOf(twin(2, null).ref).placement)
            assertEquals(listOf<Long?>(null), world.allNotes().map { it.providerId })
        }

    @Test
    fun `a row keeps what it holds while a part of its message cannot be read, and search still finds it`() =
        runBlocking<Unit> {
            world.store.add(READ)
            world.import.run()
            world.derived.useWriterConnection { connection ->
                connection.usePrepared("UPDATE message SET code_protected = 1, code_alerted = 1") { it.step() }
            }
            world.store.replace(READ.ref, UNREAD)
            val search =
                StoredSearchRepository(world.databases, world.store, world.phone) { OwnNumbers() }
            val found = search.search("caption", SearchFilter(), null, 10).messages
            assertEquals(listOf(world.exactOf(UNREAD)), found.map { it.handle.exactPrint })

            world.writer.write(listOf(UNREAD), Origin.NEW)

            val row = world.rowOf(READ.ref)
            assertEquals(true to true, row.codeProtected to row.codeAlerted)
        }
}
