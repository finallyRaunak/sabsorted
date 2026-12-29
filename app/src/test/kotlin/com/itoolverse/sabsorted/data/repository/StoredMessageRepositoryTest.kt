// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

private const val A = 1
private const val B = 2
private const val C = 3
private const val D = 4
private const val E = 5
private const val F = 6
private const val G = 7

/** The same messages and decisions, read with each state the two databases can be in. */
class StoredMessageRepositoryTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }
    private lateinit var messages: List<StoredMessage>

    private fun setUp(indexed: (List<StoredMessage>) -> List<StoredMessage> = { it }) =
        runBlocking {
            messages =
                listOf(
                    world.message(1, A),
                    world.message(2, B),
                    world.message(3, C),
                    world.message(4, D),
                    world.message(5, E),
                    world.message(6, A),
                    world.message(7, F, box = MessageBox.DRAFT),
                )
            val rows = indexed(messages)
            if (rows.isNotEmpty()) world.index(*rows.toTypedArray())
            world.bin(messages[1])
            world.archive(C)
            world.spam(D)
            world.block(E)
            world.star(messages[5])
        }

    private fun assertDecisionsHold() =
        runBlocking {
            assertEquals(listOf(6L), world.chats())
            assertEquals(listOf(3L), world.chats(MessagePlace.ARCHIVE))
            assertEquals(listOf(4L), world.chats(MessagePlace.SPAM))
            assertEquals(listOf(5L), world.chats(MessagePlace.BLOCKED))
            assertEquals(listOf(2L), world.chats(MessagePlace.BIN))
            assertEquals(listOf(6L, 1L), world.chat(A, limit = 1))
            assertEquals(listOf(3L), world.chat(C))
            assertEquals(emptyList<Long>(), world.chat(B))
        }

    private fun assertEverythingShows() =
        runBlocking {
            assertEquals(listOf(6L, 5L, 4L, 3L, 2L), world.chats(limit = 2))
            assertEquals(listOf(6L, 1L), world.chat(A, limit = 1))
            assertEquals(listOf(2L), world.chat(B))
        }

    @Test
    fun withNeitherDatabaseEveryMessageShowsOnceAndStarredSaysItCannotBeRead() {
        setUp()
        world.derivedThere = false
        world.userThere = false

        assertEverythingShows()
        assertThrows(ListUnavailable::class.java) { runBlocking { world.starred() } }
    }

    @Test
    fun withOnlyTheDecisionsTheyHoldOverTheStore() {
        setUp()
        world.derivedThere = false

        assertDecisionsHold()
        assertEquals(listOf(6L), runBlocking { world.starred() })
    }

    @Test
    fun withOnlyTheIndexHiddenPlacesStillHold() {
        setUp()
        // Every message was read in, so the rows alone can say what is hidden.
        runBlocking { sync.derived.dao().putState(SyncKey.IMPORT_FINISHED, "1") }
        world.userThere = false

        assertDecisionsHold()
        assertThrows(ListUnavailable::class.java) { runBlocking { world.starred() } }
    }

    @Test
    fun beforeTheImportStartsTheStoreIsListedWithTheDecisions() {
        setUp { emptyList() }

        assertDecisionsHold()
        assertEquals(listOf(6L), runBlocking { world.starred() })
    }

    @Test
    fun halfWayThroughAnImportEachMessageShowsOnce() {
        setUp { it.filter { message -> message.ref.id % 2 == 1L } }

        assertDecisionsHold()
        assertEquals(listOf(6L), runBlocking { world.starred() })
    }

    @Test
    fun afterTheImportTheListsAreTheSame() {
        setUp()

        assertDecisionsHold()
        assertEquals(listOf(6L), runBlocking { world.starred() })
    }

    @Test
    fun anIdUsedAgainIsNeitherHiddenNorStarredByWhatWasDecidedForTheOldMessage() {
        setUp()
        reuse(2, G, MADE_UP_TIME + 100_000_000)
        reuse(4, D + 10, messages[3].dateMs)
        reuse(6, A, messages[5].dateMs)

        runBlocking {
            assertEquals(listOf(2L, 6L, 4L), world.chats(limit = 1))
            assertEquals(emptyList<Long>(), world.chats(MessagePlace.BIN))
            assertEquals(emptyList<Long>(), world.chats(MessagePlace.SPAM))
            assertEquals(listOf(2L), world.chat(G))
            assertEquals(listOf(6L, 1L), world.chat(A))
            assertEquals(emptyList<Long>(), world.starred())
        }
    }

    private fun reuse(
        id: Long,
        sender: Int,
        dateMs: Long,
    ) = sync.store.replace(
        world.ref(id),
        storedSms(id = id, address = phoneSender(sender), body = "Another made-up note.", dateMs = dateMs),
    )

    @Test
    fun pagingDoesNotSortAnything() {
        setUp { it.take(3) }
        sync.sorted = 0

        assertDecisionsHold()

        assertEquals(0, sync.sorted)
    }

    // Lets the collector and the two it starts run.
    private suspend fun settle() = repeat(10) { yield() }

    @Test
    fun aChangeOfTheStoreOrOfADatabaseIsAnnounced() =
        runBlocking {
            val database = MutableSharedFlow<Unit>()
            val changes = world.repository(observed = listOf(database)).changes()
            var seen = 0
            val collecting = launch { changes.collect { seen++ } }
            settle()

            world.message(1)
            settle()
            database.emit(Unit)
            settle()

            assertEquals(2, seen)
            collecting.cancel()
            assertEquals(ImportProgress.NotStarted, world.repository().importProgress.first())
        }
}
