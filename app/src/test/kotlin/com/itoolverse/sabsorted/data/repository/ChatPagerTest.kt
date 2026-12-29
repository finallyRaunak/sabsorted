// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val DAY = 86_400_000L

class ChatPagerTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }

    @Test
    fun aChatIsUnderArchiveOnlyWhileItsNewestMessageIsArchived() =
        runBlocking {
            val old = world.message(1, sender = 1)
            world.message(2, sender = 2)
            world.index(old)
            world.archive(1)
            assertEquals(listOf(2L), world.chats())
            assertEquals(listOf(1L), world.chats(MessagePlace.ARCHIVE))

            world.message(3, sender = 1)

            assertEquals(listOf(3L, 2L), world.chats())
            assertEquals(emptyList<Long>(), world.chats(MessagePlace.ARCHIVE))
            assertEquals(listOf(3L, 1L), world.chat(1))
        }

    @Test
    fun aDraftNewerThanTheArchivedMessagesDoesNotTakeTheirChatOutOfArchive() =
        runBlocking {
            world.message(1, sender = 1)
            world.archive(1)
            world.index(world.message(2, sender = 1, box = MessageBox.DRAFT))

            assertEquals(listOf(1L), world.chats(MessagePlace.ARCHIVE))
            assertEquals(emptyList<Long>(), world.chats())
        }

    @Test
    fun aMessageDatedFarBehindButSentNowBringsItsChatBackFromArchive() =
        runBlocking {
            world.message(1, sender = 1)
            world.message(2, sender = 2)
            world.archive(1)
            world.message(3, sender = 1, dateMs = 1_000, dateSentMs = MADE_UP_TIME + DAY)

            val found =
                world
                    .repository(ListReading(pageSize = 1))
                    .chats(MessagePlace.INBOX)
                    .all(1)

            assertEquals(setOf(2L, 3L), found.map { it.newest.handle.ref.id }.toSet())
            assertEquals(2, found.size)
        }

    @Test
    fun aRowListedByItsSendingTimeComesFirstHoweverFarDownTheStoreItIs() =
        runBlocking {
            val late = world.message(1, sender = 1, dateMs = 1_000, dateSentMs = MADE_UP_TIME + DAY)
            (2L..5L).forEach { world.message(it, sender = it.toInt()) }
            world.index(late)

            val first =
                world
                    .repository(ListReading(pageSize = 2))
                    .chats(MessagePlace.INBOX)
                    .next(2)

            assertEquals(listOf(1L, 5L), first.map { it.newest.handle.ref.id })
            assertEquals(MADE_UP_TIME + DAY, first.first().newest.listDateMs)
            assertEquals(listOf(1L, 5L, 4L, 3L, 2L), world.chats(limit = 2))
        }

    @Test
    fun aCategoryTabShowsTheNewestSortedMessageOfThatCategoryInEachChat() =
        runBlocking {
            val money = world.message(1, sender = 1, body = "Made-up note.")
            val other = world.message(2, sender = 1, body = "Another made-up note.")
            world.message(3, sender = 2)
            world.index(money, other)
            val row = sync.rowOf(money.ref)
            sync.derived.dao().updatePlacement(row.rowId, Category.MONEY, null, MessagePlace.INBOX, "")
            world.userThere = false

            assertEquals(listOf(1L), world.chats(category = Category.MONEY))
            assertEquals(listOf(3L, 2L), world.chats())
            val shown =
                world
                    .repository()
                    .chats(MessagePlace.INBOX)
                    .next(1)
                    .single()
            assertNull("a message without a row is not sorted", shown.newest.category)
        }

    @Test
    fun aPinnedChatSaysSo() =
        runBlocking {
            world.message(1, sender = 1)
            world.message(2, sender = 2)
            sync.decisions.setPinned(world.key(1), true)

            val found = world.repository().chats(MessagePlace.INBOX).all(5)

            assertEquals(listOf(false, true), found.map { it.isPinned })
        }

    @Test
    fun aChatKeepsItsKeyWhenItsMessagesGetRows() =
        runBlocking {
            val first = world.message(1, sender = 1)
            world.message(2, sender = 1)
            val pager = world.repository().chats(MessagePlace.INBOX)
            val before = pager.next(5).single().chatKey

            world.index(first)

            assertEquals(before, sync.rowOf(first.ref).chatKey)
            assertEquals(listOf(2L), world.chats())
        }

    @Test
    fun aPageIsGivenShortRatherThanReadingFarDownForTheNextChat() =
        runBlocking {
            world.message(1, sender = 2)
            (2L..30L).forEach { world.message(it, sender = 1) }
            val pager =
                world.repository(ListReading(pageSize = 5, pagesPerCall = 2)).chats(MessagePlace.INBOX)
            var reads = 0
            sync.store.onCall = { if (it == "newestStubs") reads++ }

            val first = pager.next(5)
            assertEquals(listOf(30L), first.map { it.newest.handle.ref.id })
            assertEquals(2, reads)
            assertEquals(listOf(1L), pager.all(5).map { it.newest.handle.ref.id })
            assertEquals(6, reads)
        }
}
