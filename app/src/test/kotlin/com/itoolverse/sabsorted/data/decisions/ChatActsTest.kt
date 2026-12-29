// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.DecisionOutcome
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatActsTest {
    @get:Rule val world = DecisionWorld()

    private val repo get() = world.repo

    private fun sms(
        id: Long,
        body: String = "Made-up test message $id.",
        from: String = phoneSender(1),
    ) = storedSms(id = id, address = from, body = body)

    private suspend fun ready() {
        world.seed()
        world.catchUp.run()
    }

    @Test
    fun aStoreThatDoesNotAnswerIsSaidSoWhenAChatIsBroughtBack() =
        runBlocking {
            ready()
            val withRow = world.receive(sms(1))
            val without = world.store.add(sms(2))
            val chat = world.rowOf(withRow).chatKey
            repo.setArchived(chat, true)
            world.store.ready = false

            assertFalse(world.writer.unarchive(chat))

            assertNull(world.noteAt(withRow)?.archivedAt)
            assertNotNull(world.noteAt(without)?.archivedAt)
            world.store.ready = true
            assertTrue(world.writer.unarchive(chat))
            assertNull(world.noteAt(without)?.archivedAt)
        }

    @Test
    fun aNewMessageBringsBackAlsoWhatHasNoRowWithoutReadingTheRest() =
        runBlocking {
            ready()
            val withRow = world.receive(sms(1))
            val chat = world.rowOf(withRow).chatKey
            repo.setArchived(chat, true)
            val calls = mutableListOf<String>()
            world.store.onCall = { calls += it }

            world.writer.unarchive(chat)

            assertNull(world.noteAt(withRow)?.archivedAt)
            assertTrue(calls.isEmpty())
        }

    @Test
    fun archivingAChatReachesSentMessagesAndThoseWithoutARow() =
        runBlocking {
            ready()
            val received = world.receive(sms(1))
            val sent = world.receive(storedSms(id = 2, address = phoneSender(1), box = MessageBox.SENT))
            val unread = world.store.add(sms(3))
            val other = world.receive(sms(4, from = phoneSender(2)))
            val chat = world.rowOf(received).chatKey

            val archived = repo.setArchived(chat, true)

            listOf(received, sent, unread).forEach { assertNotNull(world.noteAt(it)?.archivedAt) }
            assertNull(world.noteAt(other))
            assertEquals(MessagePlace.ARCHIVE, world.placeOf(sent))
            repo.undo(checkNotNull(archived.undo))
            listOf(received, sent, unread).forEach { assertNull(world.noteAt(it)?.archivedAt) }
            assertEquals(MessagePlace.INBOX, world.placeOf(sent))
        }

    @Test
    fun aChatWithNoMessageLeftIsSaidToHaveChanged() =
        runBlocking {
            ready()

            assertEquals(DecisionOutcome.MESSAGE_CHANGED, repo.setArchived(phoneSender(9), true).outcome)
        }

    @Test
    fun aNewMessageBringsTheWholeChatBack() =
        runBlocking {
            ready()
            val first = world.receive(sms(1))
            val other = world.receive(sms(2, from = phoneSender(2)))
            val unread = world.store.add(sms(3))
            val chat = world.rowOf(first).chatKey
            repo.setArchived(chat, true)
            repo.setArchived(world.rowOf(other).chatKey, true)

            world.writer.unarchive(chat)
            world.catchUp.run()

            assertNull(world.noteAt(first)?.archivedAt)
            assertNull(world.noteAt(unread)?.archivedAt)
            assertEquals(MessagePlace.INBOX, world.placeOf(first))
            assertEquals(MessagePlace.ARCHIVE, world.placeOf(other))
        }

    private suspend fun manyInOneChat(): String {
        world.catchUp.run()
        (1L..1_203L).forEach { world.receive(sms(it)) }
        return world.rowOf(MessageRef(MessageKind.SMS, 1)).chatKey
    }

    private suspend fun archivedRows() = world.rows().count { it.placement == MessagePlace.ARCHIVE }

    @Test
    fun oneActReachesEveryMessageOfALongChatAlsoAfterADeathInside() =
        runBlocking {
            world.seed()
            val chat = manyInOneChat()
            // The act writes a little over 2,400 times and the catch-up after it 1,200 times.
            world.driver.dieAt = world.driver.steps + 3_100
            repo.setArchived(chat, true)
            assertTrue(world.driver.died)

            world.restart()
            assertTrue("part of the rows were placed", archivedRows() in 1 until 1_203)
            world.catchUp.run()

            assertEquals(1_203, archivedRows())
            assertTrue(world.store.maxPageAsked <= PAGE)
        }

    @Test
    fun aDeathWhileTheNotesAreWrittenLeavesNoneOfThem() =
        runBlocking {
            world.seed()
            val chat = manyInOneChat()
            world.driver.dieAt = world.driver.steps + 700

            assertEquals(DecisionOutcome.UNAVAILABLE, repo.setArchived(chat, true).outcome)

            world.restart()
            world.catchUp.run()
            assertEquals(0, archivedRows())
            assertTrue(
                world.user
                    .dao()
                    .archivedNotes(0, PAGE)
                    .isEmpty(),
            )
        }
}
