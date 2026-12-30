// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.db.KeeperWorld
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val CHATS = 20

class ListedActsTest {
    @get:Rule val world = KeeperWorld()

    private val repo get() = world.repo

    private suspend fun done(act: Decided) = assertEquals(DecisionOutcome.DONE, act.outcome)

    private suspend fun assertKept() {
        val before = world.everyList()
        world.rebuildFromNothing()
        assertEquals(before, world.everyList())
    }

    /** Chat [sender] has the messages of these ids, newest first. */
    private fun idsOf(sender: Int) = listOf(2, 1, 0).map { sender * 3L - it }.reversed()

    private suspend fun handleOf(id: Long) = world.handle(checkNotNull(world.lateMessage(id)))

    private suspend fun flags(): Map<Long, List<Any?>> =
        (1L..CHATS * 3 + 4)
            .mapNotNull { id ->
                world.noteAt(id)?.let {
                    id to
                        listOf(
                            it.starredAt,
                            it.archivedAt,
                            it.binAt,
                            it.correctedCategory,
                            it.markedSpamAt,
                            it.notSpamAt,
                        )
                }
            }.filter { (_, marks) -> marks.any { it != null } }
            .toMap()

    private suspend fun markedChats() {
        (1..CHATS).forEach { sender -> idsOf(sender).forEach { world.message(it, sender) } }
        world.importAll()
        // Not yet read by the app: four chats have a message without a row.
        (1..4).forEach { world.message(CHATS * 3L + it, sender = 15 + it) }
        (1..5).forEach { done(repo.setStarred(handleOf(idsOf(it).last()), true)) }
        (6..8).forEach { done(repo.setStarred(handleOf(idsOf(it).first()), true)) }
        done(repo.setStarred(handleOf(CHATS * 3L + 1), true))
        done(repo.moveTo(handleOf(idsOf(9).last()), Category.MONEY, false))
        done(repo.moveTo(handleOf(idsOf(10).last()), Category.OFFERS, true))
        done(repo.setArchived(world.key(11), true))
        done(repo.setArchived(world.key(12), true))
        done(repo.markSpam(world.key(13)))
        done(repo.notSpam(idsOf(13).map { handleOf(it) }))
        done(repo.setPinned(world.key(14), true))
        done(repo.setOnList(world.key(15), SenderList.MUTED, true))
    }

    @Test
    fun undoAfterDeletingTwentyChatsBringsAllOfThemBackAsTheyWere() =
        runBlocking {
            markedChats()
            val before = world.everyList()
            val flagsBefore = flags()
            val chosen =
                (1..CHATS).flatMap { sender ->
                    world.lists
                        .chat(world.key(sender))
                        .all(10)
                        .map { it.handle }
                }
            assertEquals(CHATS * 3 + 4, chosen.size)

            val deleted = repo.moveToBin(chosen)

            done(deleted)
            assertEquals(emptyList<Long>(), world.chatsIn(MessagePlace.INBOX))
            assertEquals(emptyList<Long>(), world.chatsIn(MessagePlace.ARCHIVE))
            assertEquals(CHATS, world.chatsIn(MessagePlace.BIN).size)
            assertTrue(
                world.lists
                    .starred()
                    .all(10)
                    .isEmpty(),
            )

            assertEquals(DecisionOutcome.DONE, repo.undo(checkNotNull(deleted.undo)))

            assertEquals(before, world.everyList())
            assertEquals(flagsBefore, flags())
            world.sync.onStoreChanged()
            assertKept()
            assertEquals(flagsBefore, flags())
        }

    @Test
    fun markingReadAndUnreadChangesThatMessageAloneAndTheListsFollow() =
        runBlocking {
            val first = world.message(1)
            world.message(2)
            world.message(3, sender = 2)
            world.importAll()

            for (read in listOf(true, false)) {
                val answer = world.store.setRead(listOf(world.handle(first)), read, OwnNumbers())

                assertEquals(1, (answer as StoreAnswer.Rows).value)
                assertEquals(
                    listOf(read, false, false),
                    (1L..3L).map { checkNotNull(world.lateMessage(it)).isRead },
                )
                assertEquals(listOf(2L to false, 1L to read), world.chatLines(world.key(1)).map { it.id to it.isRead })
                world.sync.onStoreChanged()
                assertEquals(listOf(read, false, false), (1L..3L).map { world.rowOf(it).isRead })
            }
        }

    @Test
    fun aMessageOfEveryCategoryShowsInAllAndIsFound() =
        runBlocking {
            val messages = Category.entries.mapIndexed { index, _ -> world.message(index + 1L, sender = index + 1) }
            world.importAll()
            Category.entries.zip(messages).forEach { (category, message) ->
                done(repo.moveTo(world.handle(message), category, false))
            }
            val newestFirst = messages.map { it.ref.id }.reversed()

            assertEquals(newestFirst, world.chatsIn(MessagePlace.INBOX))
            assertEquals(newestFirst, world.found("made"))
            Category.entries.zip(messages).forEach { (category, message) ->
                val tab = world.chatsIn(MessagePlace.INBOX, category)
                assertEquals("$category", listOf(message.ref.id), tab)
            }
            assertKept()
        }

    @Test
    fun aMutedGroupLeavesTheChatsOfItsMembersAsTheyAre() =
        runBlocking {
            world.message(1, sender = 1)
            world.message(2, sender = 2)
            val parties = listOf(Party(PartyRole.FROM, phoneSender(1)), Party(PartyRole.TO, phoneSender(2)))
            world.store.add(storedMms(id = 1, parties = parties, dateMs = MADE_UP_TIME))
            world.importAll()
            val group = world.rows().single { it.kind == MessageKind.MMS }.chatKey
            val keys = listOf(group, world.key(1), world.key(2))

            done(repo.setGroupMuted(group, true))

            suspend fun muted() =
                checkNotNull(world.keeper.user { it.dao().chatDecisions(keys) })
                    .filter { it.mutedAt != null }
                    .map { it.chatKey }
            assertEquals(listOf(group), muted())
            assertEquals(emptyList<String>(), repo.listed(SenderList.MUTED).first())
            world.rebuildFromNothing()
            assertEquals(listOf(group), muted())
            assertEquals(emptyList<String>(), repo.listed(SenderList.MUTED).first())
            assertNull(world.keeper.user { it.dao().chatDecisions(listOf(world.key(1))) }!!.singleOrNull())
            assertNotNull(world.keeper.user { it.dao().chatDecisions(listOf(group)) }!!.singleOrNull())
        }
}
