// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.sync.SyncWorld
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

class MessagePagerTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }

    private suspend fun Pager<ShownMessage>.ids(limit: Int) = next(limit).map { it.handle.ref.id }

    @Test
    fun rowsAndMessagesThatComeAndGoBetweenPagesCauseNoSkipAndNoRepeat() =
        runBlocking {
            val all = (1L..9L).map { world.message(it) }
            world.index(all[1], all[2], all[7])
            val pager = world.repository(ListReading(pageSize = 3)).chat(world.key(1))
            assertEquals(listOf(9L, 8L), pager.ids(2))

            world.index(all[8], all[6], all[5], all[0])
            sync.derived.dao().deleteRows(listOf(sync.rowOf(all[2].ref).rowId))
            world.message(10)
            sync.store.remove(all[4].ref)

            assertEquals(listOf(7L, 6L, 4L), pager.ids(3))
            assertEquals(listOf(3L, 2L, 1L), pager.ids(10))
            assertEquals(emptyList<Long>(), pager.ids(10))
        }

    @Test
    fun messagesOfTheSameTimeAreEachGivenOnce() =
        runBlocking {
            val all = (1L..7L).map { world.message(it, dateMs = MADE_UP_TIME) }
            world.index(all[0], all[3], all[6])

            val pager = world.repository(ListReading(pageSize = 2)).chat(world.key(1))

            assertEquals((7L downTo 1L).toList(), pager.all(3).map { it.handle.ref.id })
        }

    @Test
    fun noMoreThanOnePageIsReadAhead() =
        runBlocking {
            (1L..50L).forEach { world.message(it) }
            var reads = 0
            sync.store.onCall = { if (it == "read") reads++ }
            val pager = world.repository(ListReading(pageSize = 10)).chat(world.key(1))

            assertEquals(5, pager.ids(5).size)
            assertEquals(1, reads)
            assertEquals(5, pager.ids(5).size)
            assertEquals(1, reads)
        }

    @Test
    fun manyRowsListedLaterThanTheStoreDatesThemAreReadAPageAtATime() =
        runBlocking {
            val late = (1L..10L).map { world.message(it, dateMs = it, dateSentMs = MADE_UP_TIME * 2 + it) }
            (11L..14L).forEach { world.message(it) }
            world.index(*late.toTypedArray())
            var reads = 0
            sync.store.onCall = { if (it == "read") reads++ }
            val pager = world.repository(ListReading(pageSize = 2)).chat(world.key(1))

            assertEquals(listOf(10L), pager.ids(1))
            assertEquals("the walked page and one page of late rows", 2, reads)
            assertEquals((9L downTo 1L).toList() + (14L downTo 11L).toList(), pager.all(3).map { it.handle.ref.id })
        }

    @Test
    fun aStoreThatCannotBeReadIsAFailureAndTheNextCallGoesOnWhereItWas() {
        runBlocking { (1L..5L).forEach { world.message(it) } }
        val pager = world.repository(ListReading(pageSize = 2)).chat(world.key(1))
        runBlocking { assertEquals(listOf(5L, 4L), pager.ids(2)) }

        sync.store.onCall = { if (it == "read") sync.store.failNext = 1 }
        assertThrows(ListUnavailable::class.java) { runBlocking { pager.next(2) } }

        sync.store.onCall = {}
        runBlocking {
            assertEquals(listOf(3L, 2L), pager.ids(2))
            sync.store.ready = false
            assertThrows(ListUnavailable::class.java) { runBlocking { pager.next(2) } }
        }
    }

    @Test
    fun whatWasFoundBeforeTheStoreFailedIsGiven() =
        runBlocking {
            (1L..5L).forEach { world.message(it) }
            val pager = world.repository(ListReading(pageSize = 2)).chat(world.key(1))
            var reads = 0
            sync.store.onCall = { if (it == "read" && ++reads == 2) sync.store.failNext = 1 }

            assertEquals(listOf(5L, 4L), pager.ids(5))
            assertEquals(listOf(3L, 2L, 1L), pager.ids(5))
        }

    @Test
    fun anIndexThatThrowsIsNoFailureOfTheList() =
        runBlocking {
            val message = world.message(1)
            world.index(message)
            world.onIndex = { error("made-up damage") }

            assertEquals(listOf(1L), world.chat(1))
            assertEquals(listOf(1L), world.chats())
        }
}
