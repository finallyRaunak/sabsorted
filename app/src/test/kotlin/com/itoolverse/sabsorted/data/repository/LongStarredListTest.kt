// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.KeeperWorld
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val STORED = 600
private const val MINUTE = 60_000L

class LongStarredListTest {
    @get:Rule val world = KeeperWorld()

    private suspend fun star(id: Long) {
        val message = checkNotNull(world.lateMessage(id))
        assertEquals(DecisionOutcome.DONE, world.repo.setStarred(world.handle(message), true).outcome)
    }

    // Two messages share each time, so that order within a time is met too.
    private fun dateOf(id: Long) = MADE_UP_TIME + id / 2 * MINUTE

    private fun store(id: Long) =
        world.store.add(
            storedSms(
                id = id,
                address = phoneSender((id % 7).toInt() + 1),
                body = "Made-up note $id.",
                dateMs = dateOf(id),
                threadId = id % 7 + 1,
            ),
        )

    private suspend fun assertEveryStarredOnce(expected: Set<Long>) {
        val pager = world.lists.starred()
        val found = mutableListOf<Long>()
        var pages = 0
        do {
            val page = pager.next(20)
            found += page.map { it.handle.ref.id }
            pages++
        } while (page.isNotEmpty())
        assertTrue("many pages", pages > 20)
        assertEquals("each once", found.size, found.toSet().size)
        assertEquals(expected, found.toSet())
        assertEquals("newest first", found.map(::dateOf).sortedDescending(), found.map(::dateOf))
    }

    @Test
    fun severalHundredStarredMessagesAreEachListedOnceInOrder() =
        runBlocking {
            val (without, with) = (1L..STORED).partition { it % 3 == 0L }
            with.forEach(::store)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            without.forEach(::store)
            world.phone.now = dateOf(STORED * 2L)
            val starred = (1L..STORED).filter { it % 5 != 0L }.toSet()
            starred.forEach { star(it) }
            assertEquals("a third has no row", with.size, world.rows().size)

            assertEveryStarredOnce(starred)

            world.rebuildFromNothing()
            assertEquals(STORED, world.rows().size)
            assertEveryStarredOnce(starred)
        }
}
