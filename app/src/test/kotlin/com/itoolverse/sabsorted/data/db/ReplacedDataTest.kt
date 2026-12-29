// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.Origin
import com.itoolverse.sabsorted.data.sync.WriteResult
import com.itoolverse.sabsorted.data.user.SenderList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Writers that meet a database which was replaced, or one that is not to be had. */
class ReplacedDataTest {
    @get:Rule val world = KeeperWorld(pageSize = 1)

    private suspend fun pinnedAt() =
        checkNotNull(world.keeper.user { it.dao().chatDecisions(listOf(world.key(1))) })
            .singleOrNull()
            ?.pinnedAt

    @Test
    fun anUndoFromAReplacedUserDbAnswersFalseAndChangesNothing() =
        runBlocking {
            world.message(1)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            val old = checkNotNull(world.repo.setPinned(world.key(1), true).undo)
            world.replace(USER)
            // The same act on the new file, under the same change number.
            assertEquals(DecisionOutcome.DONE, world.repo.setPinned(world.key(1), true).outcome)

            assertFalse(world.decisions.undo(old))

            assertNotNull(pinnedAt())
        }

    private suspend fun readEverything() {
        assertEquals(ImportEnd.FINISHED, world.import.run())
        assertEquals(listOf(1L, 2L, 3L), world.rows().map { it.providerId }.sorted())
    }

    @Test
    fun anImportThatMeetsAReplacedDerivedDbFailsAndTheNextRunReadsEverything() =
        runBlocking {
            (1L..3L).forEach { world.message(it) }
            var pages = 0
            world.store.onCall = { if (it == "newestFirst" && ++pages == 3) runBlocking { world.replace(DERIVED) } }

            assertEquals(ImportEnd.FAILED, world.import.run())

            world.store.onCall = {}
            readEverything()
        }

    @Test
    fun aFinishedImportIsNotRecordedInADerivedDbThatReplacedTheOneThatHeldIt() =
        runBlocking {
            (1L..3L).forEach { world.message(it) }
            readEverything()
            // user.db has not heard of it, so the next run tells it, and derived.db goes meanwhile.
            world.keeper.user { database ->
                val dao = database.dao()
                val info = checkNotNull(dao.info())
                dao.putInfo(info.copy(importedAt = null))
            }
            var asked = false
            world.phone.ready = true
            world.onAccess = {
                if (!asked) {
                    asked = true
                    runBlocking { world.replace(DERIVED) }
                }
            }

            assertEquals(ImportEnd.FAILED, world.import.run())

            world.onAccess = {}
            readEverything()
        }

    @Test
    fun aPageSortedWithTheRulesOfAReplacedUserDbIsNotWritten() =
        runBlocking {
            assertEquals(DecisionOutcome.DONE, world.repo.addWordRule(listOf("quartz")).outcome)
            val message = world.message(1, body = "Made-up quartz note.")
            world.beforeSort = { world.replace(USER) }

            assertEquals(WriteResult.FAILED, world.writer.write(listOf(message), Origin.NEW))
            assertEquals(emptyList<Any>(), world.rows())

            world.beforeSort = {}
            assertEquals(WriteResult.WRITTEN, world.writer.write(listOf(message), Origin.NEW))
            assertEquals("", world.rowOf(1).wordRuleIds)
            assertEquals(MessagePlace.INBOX, world.rowOf(1).placement)
        }

    @Test
    fun rowsSortedBeforeAUserDbWasReplacedLoseItsWordRuleNumbersWhenWrittenAgain() =
        runBlocking {
            assertEquals(DecisionOutcome.DONE, world.repo.addWordRule(listOf("quartz")).outcome)
            val message = world.message(1, body = "Made-up quartz note.")
            assertEquals(WriteResult.WRITTEN, world.writer.write(listOf(message), Origin.NEW))
            assertTrue(world.rowOf(1).wordRuleIds.isNotEmpty())
            // Replaced while nothing runs: derived.db still holds the numbers of the old file.
            world.replace(USER)
            // The first rule of the new file gets the number the old one had, and no catch-up has run since.
            assertEquals(DecisionOutcome.DONE, world.decisions.addWordRule(listOf("marble")).outcome)

            assertEquals(WriteResult.WRITTEN, world.writer.write(listOf(message), Origin.REBUILD))

            assertEquals("", world.rowOf(1).wordRuleIds)
            assertEquals(MessagePlace.INBOX, world.rowOf(1).placement)
        }

    @Test
    fun aCatchUpWritesNoRowOnceUserDbIsNotToBeHad() =
        runBlocking {
            val message = world.message(1)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            assertEquals(DecisionOutcome.DONE, world.decisions.moveToBin(listOf(world.handle(message))).outcome)
            // Damage is met in user.db by another, while the catch-up holds it.
            world.onSimsAsked = {
                world.faults.damage(USER)
                world.keeper.user { it.dao().info() }
            }

            assertFalse(world.catchUp.run())

            assertEquals(MessagePlace.INBOX, world.rowOf(1).placement)
        }

    @Test
    fun nothingIsWrittenOrSaidToBeSavedWhileUserDbIsNotToBeHad() =
        runBlocking {
            val first = world.message(1)
            world.message(2)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            val late = world.message(3)
            world.faults.hold(USER)

            assertEquals(WriteResult.FAILED, world.writer.write(listOf(late), Origin.NEW))
            assertEquals(ImportEnd.FAILED, world.import.run())
            assertEquals(2, world.rows().size)
            val decided = world.repo.setStarred(world.handle(first), true)
            val listed = world.repo.setOnList(world.key(1), SenderList.BLOCKED, true)

            assertEquals(DecisionOutcome.UNAVAILABLE, decided.outcome)
            assertEquals(DecisionOutcome.UNAVAILABLE, listed.outcome)
            world.faults.free(USER)
            assertNull(world.noteAt(1)?.starredAt)
        }

    @Test
    fun aDecisionWhoseTransactionMeetsDamageInUserDbIsNotSaidToBeSaved() =
        runBlocking {
            val message = world.message(1)
            assertEquals(ImportEnd.FINISHED, world.import.run())
            val saved = world.save()
            val before = world.faults.stepsOf(USER)
            world.repo.setPinned(world.key(1), true)
            val statements = world.faults.stepsOf(USER) - before

            (1..statements).forEach { step ->
                world.restore(saved)
                world.faults.damage(USER, step)
                val outcome = world.repo.setPinned(world.key(1), true).outcome
                world.faults.free(USER)
                val isThere = pinnedAt() != null
                // Damage that the catch-up meets sets the file aside after the answer was given.
                assertTrue("step $step of ${message.ref}", outcome == DecisionOutcome.DONE || !isThere)
            }
        }
}
