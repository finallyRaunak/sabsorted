// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// A row can say that a message is hidden while the message no longer fits the row: a part cannot be read, or
// another app changed its text in place. Such a message is shown, so each list has to read it to tell.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val MINUTE = 60_000L

private fun picture(hash: String?) =
    storedMms(
        id = 1,
        parties = listOf(Party(PartyRole.FROM, phoneSender(1))),
        dateMs = MADE_UP_TIME + MINUTE,
        parts = listOf(textPart(0, "Zebra made-up."), filePart(1, hash, byteLength = if (hash == null) 0 else 100)),
        threadId = 1,
    )

class RowNoLongerFitsTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }

    private val person by lazy { StoredDecisionRepository(sync.databases, sync.decisions, sync.catchUp) {} }

    private suspend fun started() {
        sync.startup.run()
        assertEquals(ImportEnd.FINISHED, sync.import.run())
        sync.startup.run()
    }

    /** A picture message that a word rule keeps in Spam, and after that one of its parts cannot be read. */
    private suspend fun hiddenThenUnread() {
        person.addWordRule(listOf("zebra"))
        sync.store.add(picture("made-up-hash"))
        started()
        assertEquals(listOf(1L), world.chats(MessagePlace.SPAM))
        sync.store.replace(picture(null).ref, picture(null))
    }

    /** What each chat of the inbox opens to. */
    private suspend fun opened() =
        world
            .repository()
            .chats(MessagePlace.INBOX)
            .all(50)
            .map { chat ->
                world
                    .repository()
                    .chat(chat.chatKey)
                    .all(50)
                    .size
            }

    @Test
    fun aChatShownForAMessageWithAPartUnreadOpensToIt() =
        runBlocking {
            hiddenThenUnread()
            val before = opened()
            sync.sync.onStoreChanged()
            sync.restart()
            sync.startup.run()

            assertEquals(listOf(listOf(1), listOf(1)), listOf(before, opened()))
            assertEquals(emptyList<Long>(), world.chats(MessagePlace.SPAM))
        }

    @Test
    fun aChatShownForATextChangedInPlaceOpensToIt() =
        runBlocking {
            person.addWordRule(listOf("zebra"))
            val spam = storedSms(body = "Zebra made-up.", threadId = 1)
            sync.store.add(spam)
            started()
            sync.store.replace(spam.ref, storedSms(body = "Another made-up text.", threadId = 1))
            val before = opened()
            sync.sync.onStoreChanged()

            assertEquals(listOf(listOf(1), listOf(1)), listOf(before, opened()))
        }

    @Test
    fun anActOnThatChatTakesInWhatItShows() =
        runBlocking {
            hiddenThenUnread()
            val chat =
                world
                    .repository()
                    .chats(MessagePlace.INBOX)
                    .all(50)
                    .single()

            assertEquals(DecisionOutcome.DONE, person.setArchived(chat.chatKey, true).outcome)

            assertEquals(emptyList<Long>(), world.chats(MessagePlace.INBOX))
            assertEquals(listOf(1L), world.chats(MessagePlace.ARCHIVE))
        }

    @Test
    fun itsChatIsNotUnderArchiveBesideTheInbox() =
        runBlocking {
            person.addWordRule(listOf("zebra"))
            world.message(1, 1, dateMs = MADE_UP_TIME)
            world.archive(1)
            // Read in by the first import, which brings no chat back from the archive.
            sync.store.add(picture("made-up-hash"))
            started()
            assertEquals(listOf(1L), world.chats(MessagePlace.ARCHIVE))

            sync.store.replace(picture(null).ref, picture(null))

            assertEquals(listOf(1L), world.chats(MessagePlace.INBOX))
            assertEquals(emptyList<Long>(), world.chats(MessagePlace.ARCHIVE))
            val inTabs = Category.entries.flatMap { world.chats(MessagePlace.INBOX, it) }
            val inArchiveTabs = Category.entries.flatMap { world.chats(MessagePlace.ARCHIVE, it) }
            assertEquals(listOf(1L) to emptyList<Long>(), inTabs to inArchiveTabs)
        }

    @Test
    fun withNothingArchivedNoListReadsWhatARuleHides() =
        runBlocking {
            person.addWordRule(listOf("zebra"))
            (1..300L).forEach { world.message(it, 1, body = "Zebra made-up.") }
            started()
            sync.store.messagesRead = 0

            world.chats(MessagePlace.ARCHIVE)
            Category.entries.forEach { world.chats(MessagePlace.INBOX, it) }

            assertEquals(0, sync.store.messagesRead)
        }

    @Test
    fun openingAChatOfManyHiddenByARuleReadsAFewPagesOfThemAtATime() =
        runBlocking {
            person.addWordRule(listOf("zebra"))
            (1..5_000L).forEach { world.message(it, 1, body = "Zebra made-up.") }
            world.message(5_001, 1)
            started()
            val pager = world.repository().chat(world.key(1))
            sync.store.messagesRead = 0

            val first = pager.next(50).map { it.handle.ref.id }

            assertEquals(listOf(5_001L), first)
            assertTrue("read ${sync.store.messagesRead}", sync.store.messagesRead <= 2_000)
            assertEquals(emptyList<Long>(), pager.all(50).map { it.handle.ref.id })
        }
}
