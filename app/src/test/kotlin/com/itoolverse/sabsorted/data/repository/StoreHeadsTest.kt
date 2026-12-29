// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.sync.SyncWorld
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The ids and dates of the store that the lists share. */
class StoreHeadsTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }
    private var headReads = 0

    private fun count(also: (String) -> Unit = {}) {
        sync.store.onCall = {
            if (it == "stubs") headReads++
            also(it)
        }
    }

    // Lets the collector and those it starts run.
    private suspend fun settle() = repeat(20) { yield() }

    private suspend fun MessageRepository.chatIds() = chat(world.key(1)).all(10).map { it.handle.ref.id }

    @Test
    fun theStoreChangingBetweenReadingTheHeadsAndTheMessagesNeitherFailsNorShowsAnythingTwice() =
        runBlocking {
            (1L..5L).forEach { world.message(it) }
            var changed = false
            count {
                if (it == "read" && !changed) {
                    changed = true
                    sync.store.remove(world.ref(4))
                    world.reuse(3, sender = 1, dateMs = MADE_UP_TIME * 2)
                    world.message(6)
                }
            }
            val repository = world.repository()

            val found = repository.chatIds()

            assertEquals(listOf(1L, 2L, 3L, 5L), found.sorted())
            assertEquals(listOf(3L, 6L, 5L, 2L, 1L), repository.chatIds())
        }

    @Test
    fun theHeadsAreKeptWhileChangesAreWatchedAndReadAgainAfterOne() =
        runBlocking {
            (1L..3L).forEach { world.message(it) }
            count()
            val repository = world.repository()
            val watching = launch { repository.changes().collect {} }
            settle()

            assertEquals(listOf(3L, 2L, 1L), repository.chatIds())
            val once = headReads
            assertTrue("read", once > 0)
            assertEquals(listOf(3L, 2L, 1L), repository.chatIds())
            assertEquals(once, headReads)

            sync.store.remove(world.ref(2))
            world.message(4)
            settle()

            assertEquals(listOf(4L, 3L, 1L), repository.chatIds())
            assertEquals(once * 2, headReads)
            watching.cancel()
        }

    @Test
    fun aNewMessageIsFoundEvenWhenNoChangeWasAnnounced() =
        runBlocking {
            world.message(1)
            val repository = world.repository()
            val watching = launch { repository.changes().collect {} }
            settle()
            assertEquals(listOf(1L), repository.chatIds())

            // Not let run: the signal has not arrived.
            world.message(2)

            assertEquals(listOf(2L, 1L), repository.chatIds())
            watching.cancel()
        }

    @Test
    fun twoListsAtOnceReadTheHeadsOnce() =
        runBlocking {
            (1L..3L).forEach { world.message(it) }
            count()
            // A store that lets others run while it reads, as the real one does.
            val slow =
                object : MessageStore by sync.store {
                    override suspend fun stubs(
                        kind: MessageKind,
                        afterId: Long,
                        limit: Int,
                    ): StoreAnswer<List<MessageStub>> {
                        yield()
                        return sync.store.stubs(kind, afterId, limit)
                    }
                }
            StoreHeads(slow).current()
            val once = headReads
            assertTrue("read", once > 0)
            headReads = 0
            val heads = StoreHeads(slow)

            val both = List(2) { async { heads.current() } }.awaitAll()

            assertEquals(listOf(3, 3), both.map { it.size })
            assertEquals(once, headReads)
        }

    @Test
    fun headsThatCouldNotBeReadAreAFailureAndAreNotKept() =
        runBlocking {
            (1L..3L).forEach { world.message(it) }
            val repository = world.repository()
            val watching = launch { repository.changes().collect {} }
            settle()

            sync.store.failNext = 2
            assertThrows(ListUnavailable::class.java) { runBlocking { repository.chatIds() } }
            sync.store.failNext = 0

            assertEquals(listOf(3L, 2L, 1L), repository.chatIds())
            assertEquals(listOf(3L), repository.chats(MessagePlace.INBOX).all(10).map { it.newest.handle.ref.id })
            watching.cancel()
        }

    @Test
    fun aRowTakenAwayIsMadeUpForByTheNextChangeOfTheIndex() =
        runBlocking {
            val messages = (1L..3L).map { world.message(it) }
            world.index(*messages.toTypedArray())
            val database = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
            val repository = world.repository(observed = listOf(database))
            val watching = launch { repository.changes().collect {} }
            settle()
            assertEquals(listOf(3L, 2L, 1L), repository.chatIds())

            sync.derived.dao().deleteRows(listOf(sync.rowOf(messages[1].ref).rowId))
            database.emit(Unit)
            settle()

            assertEquals(listOf(3L, 2L, 1L), repository.chatIds())
            watching.cancel()
        }
}
