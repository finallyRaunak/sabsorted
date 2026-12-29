// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.decisions.place
import com.itoolverse.sabsorted.data.decisions.snapshot
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.Origin
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.sync.WriteResult
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

private const val ORDERS = 50
private const val ORDER_LIMIT_MS = 10_000L
private const val TEST_LIMIT_MS = 120_000L
private const val MOST_YIELDS = 40

/** Of every so many orders, one meets its damage in user.db. */
private const val USER_EVERY = 4

/**
 * Every writer at once while the lists watch, with damage in a database in the middle, in [ORDERS] random orders
 * from [firstOrder] on. A wait on itself fails by the time limit.
 */
abstract class AllWriters(
    private val firstOrder: Int,
) {
    @get:Rule val world = KeeperWorld(pageSize = 2)

    /** What each act of one order answered. */
    private class Answers {
        val of = ConcurrentHashMap<String, DecisionOutcome>()
    }

    @Test(timeout = TEST_LIMIT_MS)
    fun allWritersAtOnceEndInTimeWithTheRightRows() =
        runBlocking {
            val messages = (1L..4L).map { world.message(it, sender = it.toInt()) }
            assertEquals(ImportEnd.FINISHED, world.import.run())
            // A chat in Archive, which the late message of it brings back.
            assertEquals(DecisionOutcome.DONE, world.repo.setArchived(world.key(4), true).outcome)
            val saved = world.save()
            // The pass finds a name to compare, and marks the rows of its sender.
            world.phone.contacts = listOf(Contact(phoneSender(1), "Made Up"))
            val late = world.message(5, sender = 4)
            val damaged = mutableMapOf(DERIVED to 0, USER to 0)

            (firstOrder until firstOrder + ORDERS).forEach { order ->
                val random = Random(order)
                val file = if (order % USER_EVERY == 0) USER else DERIVED
                world.restore(saved)
                // Some of the orders start with an import to do.
                if (order % 3 == 0) world.loseDerived()
                val starred = messages[random.nextInt(messages.size)]
                val answers = Answers()

                writeAll(order, random, file, starred, late, answers)

                if (!world.faults.isWaiting(file)) damaged.merge(file, 1, Int::plus)
                world.faults.free(file)
                settle(late.ref.id)
                if (file == DERIVED) {
                    assertEachDone(order, answers, starred.ref.id)
                } else {
                    assertRowsFollowUserDb(order)
                }
            }
            assertTrue("damage was met: $damaged", damaged.getValue(DERIVED) > ORDERS / 2)
            assertTrue("damage was met: $damaged", damaged.getValue(USER) > 0)
        }

    @Suppress("LongParameterList") // What one order is made of.
    private suspend fun writeAll(
        order: Int,
        random: Random,
        file: String,
        starred: StoredMessage,
        late: StoredMessage,
        answers: Answers,
    ) {
        val writers =
            listOf<suspend () -> Unit>(
                { world.import.run() },
                { answers.of["star"] = world.repo.setStarred(world.handle(starred), true).outcome },
                { answers.of["bin"] = world.repo.moveToBin(listOf(world.handle(late))).outcome },
                { answers.of["archive"] = world.repo.setArchived(world.key(2), true).outcome },
                { answers.of["spam"] = world.repo.markSpam(world.key(3)).outcome },
                { answers.of["pin"] = world.repo.setPinned(world.key(1), true).outcome },
                { world.catchUp.run() },
                { world.sync.onAppOpened() },
                { world.writer.write(listOf(late), Origin.NEW) },
                { world.lock.withLock { world.cleaner.run() } },
                { world.faults.damage(file, 1 + random.nextInt(MOST_YIELDS)) },
            ).shuffled(random)
        val yields = writers.map { random.nextInt(MOST_YIELDS) }

        assertNotNull(
            "order $order did not end",
            withTimeoutOrNull(ORDER_LIMIT_MS) {
                withContext(Dispatchers.Default) {
                    val watching = launch { world.lists.changes().collect {} }
                    coroutineScope {
                        writers.forEachIndexed { index, write ->
                            launch {
                                repeat(yields[index]) { yield() }
                                write()
                            }
                        }
                    }
                    watching.cancelAndJoin()
                }
            },
        )
    }

    // What is left over is done by the next runs.
    private suspend fun settle(late: Long) {
        // The first may meet the damage that no writer got to.
        world.import.run()
        assertEquals(ImportEnd.FINISHED, world.import.run())
        assertEquals(WriteResult.WRITTEN, world.writer.write(listOf(checkNotNull(world.lateMessage(late))), Origin.NEW))
        world.catchUp.run()
        assertEquals(PassEnd.CLEAN, world.sync.onAppOpened())
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), world.rows().map { it.providerId }.sorted())
    }

    private suspend fun assertEachDone(
        order: Int,
        answers: Answers,
        starred: Long,
    ) {
        assertEquals("order $order", List(5) { DecisionOutcome.DONE }, answers.of.values.toList())
        val places = world.rows().sortedBy { it.providerId }.map { it.placement }
        val expected =
            listOf(MessagePlace.INBOX, MessagePlace.ARCHIVE, MessagePlace.SPAM, MessagePlace.INBOX, MessagePlace.BIN)
        assertEquals("order $order", expected, places)
        assertNotNull("order $order", world.noteAt(starred)?.starredAt)
        val chat = checkNotNull(world.keeper.user { it.dao().chatDecisions(listOf(world.key(1))) })
        assertNotNull("order $order", chat.single().pinnedAt)
    }

    // The decisions that a damaged user.db held are lost with it: the rows say what the one that stays does.
    private suspend fun assertRowsFollowUserDb(order: Int) {
        val decisions = checkNotNull(world.keeper.user { it.snapshot(anyAbroad = false) })
        world.rows().forEach {
            val expected = place(it, world.noteAt(it.providerId), decisions).placement
            assertEquals("order $order, message ${it.providerId}", expected, it.placement)
        }
    }
}

class AllWritersTest : AllWriters(firstOrder = 0)

class AllWritersSecondTest : AllWriters(firstOrder = ORDERS)

class AllWritersThirdTest : AllWriters(firstOrder = 2 * ORDERS)

class AllWritersFourthTest : AllWriters(firstOrder = 3 * ORDERS)
