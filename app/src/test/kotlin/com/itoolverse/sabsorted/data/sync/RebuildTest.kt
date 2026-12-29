// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.RuleTrial
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

private const val MANY = 450

class RebuildTest {
    @get:Rule
    val world = SyncWorld()

    private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

    private fun sms(
        id: Long,
        body: String = "Made-up line $id.",
        dateMs: Long = MADE_UP_TIME + id * 1_000,
    ) = storedSms(id = id, address = phoneSender((id % 3).toInt()), body = body, dateMs = dateMs)

    private suspend fun readIn(count: Int) {
        (1L..count).forEach { world.store.add(sms(it)) }
        world.import.run()
        world.sorted = 0
    }

    private suspend fun makeStale() {
        val rows = world.rows()
        world.derived.dao().markStale(rows.mapNotNull { it.senderKey }.distinct())
    }

    private suspend fun stale(): Set<Long> {
        val rows = world.rows().filter { it.ruleVersion != RULE_VERSION }
        return rows.map { it.providerId }.toSet()
    }

    private suspend fun wordRule(word: String) {
        val info = checkNotNull(world.user.dao().info())
        val seq = info.lastChange + 1
        world.user.dao().putInfo(info.copy(lastChange = seq))
        world.user.dao().upsertSpamRule(SpamRuleRow(0, SpamRuleType.WORDS, word, world.phone.now, null, seq))
    }

    @Test
    fun `stale rows are sorted again, newest first, a page of 200 at a time and without the lock`() =
        runBlocking<Unit> {
            readIn(MANY)
            makeStale()
            val bodies = mutableListOf<String>()
            var lockHeld = false
            var run: Job? = null
            world.beforeSort = {
                bodies += it.body
                lockHeld = lockHeld || world.lock.isHeld
                if (bodies.size == REBUILD_BATCH + 1) checkNotNull(run).cancel()
            }
            run = launch { world.rebuild.run() }
            run.join()

            assertFalse(lockHeld)
            assertEquals("Made-up line $MANY.", bodies.first())
            assertEquals((1L..MANY - REBUILD_BATCH).toSet(), stale())

            world.beforeSort = {}
            assertEquals(PassEnd.CLEAN, world.rebuild.run())
            assertEquals(emptySet<Long>(), stale())
        }

    @Test
    fun `a message that is gone, or has another date, is left to the light pass`() =
        runBlocking<Unit> {
            readIn(4)
            makeStale()
            world.store.remove(ref(2))
            world.store.replace(ref(3), sms(3, body = "Made-up other.", dateMs = MADE_UP_TIME + 99_000))
            val before = world.rowOf(ref(3))

            assertEquals(PassEnd.CLEAN, world.rebuild.run())

            assertEquals(setOf(2L, 3L), stale())
            assertEquals(before.exactPrint, world.rowOf(ref(3)).exactPrint)
            assertEquals(2, world.sorted)
        }

    @Test
    fun `a new word rule moves a message to Spam, a new rule version does not`() =
        runBlocking<Unit> {
            readIn(2)
            wordRule("made")
            assertEquals(PassEnd.CLEAN, world.rebuild.run())
            assertEquals(listOf(MessagePlace.SPAM, MessagePlace.SPAM), world.rows().map { it.placement })
            assertEquals("only the rules are tried", 0, world.sorted)

            world.reset()
            world.tries = { _, _, _ -> RuleTrial.NOT_MATCHED }
            wordRule("made")
            readIn(2)
            world.tries = { _, _, _ -> RuleTrial.CAUGHT }
            makeStale()
            assertEquals(PassEnd.CLEAN, world.rebuild.run())
            assertEquals(listOf(MessagePlace.INBOX, MessagePlace.INBOX), world.rows().map { it.placement })
            assertEquals(emptySet<Long>(), stale())
        }

    @Test
    fun `without access nothing is changed`() =
        runBlocking<Unit> {
            readIn(2)
            makeStale()
            world.phone.ready = false
            world.store.ready = false

            assertEquals(PassEnd.NO_ACCESS, world.rebuild.run())
            assertEquals(setOf(1L, 2L), stale())
        }

    @Test
    fun `a page that fails does not keep the older ones from being sorted`() =
        runBlocking<Unit> {
            readIn(MANY)
            makeStale()
            world.store.failNext = 1

            assertEquals(PassEnd.FAILED, world.rebuild.run())
            assertEquals((MANY - REBUILD_BATCH + 1L..MANY).toSet(), stale())
        }

    @Test
    fun `rows marked again while their page is sorted are sorted once more`() =
        runBlocking<Unit> {
            readIn(3)
            makeStale()
            var marked = false
            world.beforeSort = {
                if (!marked) world.derived.dao().markStale(emptyList())
                marked = true
            }

            assertEquals(PassEnd.CLEAN, world.rebuild.run())
            assertEquals(emptySet<Long>(), stale())
            assertEquals(6, world.sorted)
        }

    @Test
    fun `rows that are marked again every time end the run after a few passes`() =
        runBlocking<Unit> {
            readIn(3)
            makeStale()
            world.beforeSort = {
                world.derived.dao().markStale(emptyList())
            }

            assertEquals(PassEnd.FAILED, world.rebuild.run())
            assertEquals(3 * REBUILD_PASSES, world.sorted)
        }
}
