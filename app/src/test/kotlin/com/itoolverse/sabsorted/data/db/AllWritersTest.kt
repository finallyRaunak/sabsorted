// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.Origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

private const val ORDERS = 100
private const val ORDER_LIMIT_MS = 10_000L
private const val TEST_LIMIT_MS = 120_000L
private const val MOST_YIELDS = 40

/**
 * Every writer at once, with damage in derived.db in the middle, in [ORDERS] random orders from [firstOrder] on.
 * A wait on itself fails by the time limit.
 */
abstract class AllWriters(
    private val firstOrder: Int,
) {
    @get:Rule val world = KeeperWorld(pageSize = 2)

    @Test(timeout = TEST_LIMIT_MS)
    fun allWritersAtOnceEndInTimeWithTheRightRows() =
        runBlocking {
            val messages = (1L..4L).map { world.message(it, sender = it.toInt()) }
            assertEquals(ImportEnd.FINISHED, world.import.run())
            val saved = world.save()
            val late = world.message(5, sender = 5)
            var damaged = 0

            (firstOrder until firstOrder + ORDERS).forEach { order ->
                val random = Random(order)
                world.restore(saved)
                // Some of the orders start with an import to do.
                if (order % 3 == 0) world.loseDerived()
                val starred = messages[random.nextInt(messages.size)]
                var star: DecisionOutcome? = null
                var bin: DecisionOutcome? = null
                val writers =
                    listOf<suspend () -> Unit>(
                        { world.import.run() },
                        { star = world.repo.setStarred(world.handle(starred), true).outcome },
                        { bin = world.repo.moveToBin(listOf(world.handle(late))).outcome },
                        { world.catchUp.run() },
                        { world.writer.write(listOf(late), Origin.NEW) },
                        { world.lock.withLock { world.cleaner.run() } },
                        { world.faults.damage(DERIVED, 1 + random.nextInt(MOST_YIELDS)) },
                    ).shuffled(random)
                val yields = writers.map { random.nextInt(MOST_YIELDS) }

                withTimeout(ORDER_LIMIT_MS) {
                    withContext(Dispatchers.Default) {
                        coroutineScope {
                            writers.forEachIndexed { index, write ->
                                launch {
                                    repeat(yields[index]) { yield() }
                                    write()
                                }
                            }
                        }
                    }
                }

                if (!world.faults.isWaiting(DERIVED)) damaged++
                world.faults.free(DERIVED)
                assertEquals("order $order", DecisionOutcome.DONE, star)
                assertEquals("order $order", DecisionOutcome.DONE, bin)
                settle(order, late.ref.id, starred.ref.id)
            }
            assertTrue("damage was met in $damaged orders", damaged > ORDERS / 2)
        }

    // What is left over is done by the next runs.
    private suspend fun settle(
        order: Int,
        binned: Long,
        starred: Long,
    ) {
        // The first may meet the damage that no writer got to.
        world.import.run()
        assertEquals("order $order", ImportEnd.FINISHED, world.import.run())
        world.writer.write(listOf(checkNotNull(world.lateMessage(binned))), Origin.NEW)
        world.catchUp.run()
        val rows = world.rows()
        assertEquals("order $order", listOf(1L, 2L, 3L, 4L, 5L), rows.map { it.providerId }.sorted())
        rows.forEach {
            val place = if (it.providerId == binned) MessagePlace.BIN else MessagePlace.INBOX
            assertEquals("order $order, message ${it.providerId}", place, it.placement)
        }
        assertNotNull("order $order", world.noteAt(starred)?.starredAt)
    }
}

class AllWritersTest : AllWriters(firstOrder = 0)

class AllWritersInFurtherOrdersTest : AllWriters(firstOrder = ORDERS)
