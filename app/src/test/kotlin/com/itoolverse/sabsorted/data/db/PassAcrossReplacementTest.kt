// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.db

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val TO_THE_LOCK_MS = 200L

/** The keeping in step, when a database is lost, replaced or not to be had meanwhile. */
class PassAcrossReplacementTest {
    @get:Rule val world = KeeperWorld()

    private suspend fun read(vararg ids: Long) {
        ids.forEach { world.message(it, sender = it.toInt()) }
        assertEquals(ImportEnd.FINISHED, world.import.run())
    }

    // Once, at the first call of the store named [method].
    private fun during(
        method: String,
        work: suspend () -> Unit,
    ) {
        var isDone = false
        world.store.onCall = {
            if (it == method && !isDone) {
                isDone = true
                runBlocking { work() }
            }
        }
    }

    @Test
    fun aPassWhoseDerivedDbIsReplacedIsNotCleanAndTakesNoOldMessageForANewOne() =
        runBlocking {
            read(1, 2)
            during("stubs") { world.replace(DERIVED) }

            assertEquals(PassEnd.FAILED, world.sync.onStoreChanged())

            assertTrue(world.rows().isEmpty())
        }

    @Test
    fun aPassWhoseUserDbIsReplacedIsNotCleanAndRemovesNothing() =
        runBlocking {
            read(1, 2)
            world.store.remove(world.ref(2))
            during("stubsAt") { world.replace(USER) }

            assertEquals(PassEnd.FAILED, world.sync.onStoreChanged())

            assertEquals(listOf(1L, 2L), world.rows().map { it.providerId }.sorted())
        }

    @Test
    fun noRowIsRemovedWhileUserDbCannotBeHad() =
        runBlocking {
            read(1, 2)
            world.store.remove(world.ref(2))
            world.restart()
            world.faults.hold(USER)

            assertEquals(PassEnd.FAILED, world.sync.onStoreChanged())

            world.faults.free(USER)
            assertEquals(listOf(1L, 2L), world.rows().map { it.providerId }.sorted())
            assertEquals(PassEnd.CLEAN, world.sync.onStoreChanged())
            assertEquals(listOf(1L), world.rows().map { it.providerId })
        }

    @Test
    fun aSentMessageBringsItsChatBackWhileDerivedDbCannotBeHad() =
        runBlocking {
            read(1)
            assertEquals(DecisionOutcome.DONE, world.repo.setArchived(world.key(1), true).outcome)
            assertNotNull(world.noteAt(1)?.archivedAt)
            val sent =
                storedSms(
                    id = 2,
                    address = phoneSender(1),
                    box = MessageBox.SENT,
                    threadId = 1,
                    dateMs = world.phone.now + 1_000,
                )
            world.store.add(sent)
            world.restart()
            world.faults.hold(DERIVED)

            assertEquals(PassEnd.FAILED, world.sync.onMessageStored(sent.ref))

            assertNull(world.noteAt(1)?.archivedAt)
        }

    @Test
    fun aComparisonOfContactsIsNotSavedIntoAnotherDerivedDb() =
        runBlocking {
            read(1)
            world.phone.contacts = listOf(Contact(phoneSender(1), "Made Up"))

            val compared =
                world.lock.withLock {
                    val running = async { runCatching { world.contacts.run() } }
                    // It has compared by now, and waits to mark.
                    delay(TO_THE_LOCK_MS)
                    world.replace(DERIVED)
                    running
                }

            assertTrue(compared.await().exceptionOrNull() is DatabaseUnavailable)
            val kept = checkNotNull(world.keeper.derived { it.dao().knownContacts() })
            assertTrue(kept.isEmpty())
        }
}
