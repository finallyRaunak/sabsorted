// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// Another sender or other participants under the same id, date, box and thread.

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.PassEnd
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private val FROM_FIRST = Party(PartyRole.FROM, phoneSender(1))
private val TO_SECOND = Party(PartyRole.TO, phoneSender(2))

private fun picture(vararg parties: Party) =
    storedMms(parties = parties.toList(), parts = listOf(textPart(0, "Made-up caption.")))

class ChangedPartiesTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }

    private suspend fun imported(message: StoredMessage) {
        sync.store.add(message)
        assertEquals(ImportEnd.FINISHED, sync.import.run())
    }

    private fun replaceSender(
        of: StoredMessage,
        sender: Int,
    ) = sync.store.replace(of.ref, storedSms(1, phoneSender(sender), of.body, of.dateMs, threadId = of.threadId))

    private suspend fun places() =
        MessagePlace.entries.associateWith { world.chats(it) }.filterValues { it.isNotEmpty() }

    private suspend fun chatsShown() =
        world
            .repository()
            .chats(MessagePlace.INBOX)
            .all(10)
            .map { it.chatKey }

    private suspend fun messagesOf(chatKey: String) =
        world
            .repository()
            .chat(chatKey)
            .all(10)
            .map { it.handle.ref.id }

    /** [check] as things are before anything is synced, and again after a pass and a new start. */
    private suspend fun beforeAndAfterSync(check: suspend () -> Unit) {
        check()
        assertEquals(PassEnd.CLEAN, sync.sync.onStoreChanged())
        sync.restart()
        assertEquals(true, sync.startup.run().isComplete)
        check()
    }

    @Test
    fun aChatOfAnSmsWhoseSenderChangedOpensToIt() =
        runBlocking {
            val first = world.message(1)
            assertEquals(ImportEnd.FINISHED, sync.import.run())
            replaceSender(first, 2)

            beforeAndAfterSync {
                assertEquals(listOf(world.key(2)), chatsShown())
                assertEquals(emptyList<Long>(), world.chat(1))
                assertEquals(listOf(1L), world.chat(2))
                assertEquals(mapOf(MessagePlace.INBOX to listOf(1L)), places())
            }

            assertEquals(world.key(2), sync.rowOf(first.ref).chatKey)
        }

    @Test
    fun anSmsWhoseSenderIsNowBlockedIsInBlockedAndNowhereElse() =
        runBlocking {
            val first = world.message(1)
            world.block(2)
            assertEquals(ImportEnd.FINISHED, sync.import.run())
            replaceSender(first, 2)

            beforeAndAfterSync { assertEquals(mapOf(MessagePlace.BLOCKED to listOf(1L)), places()) }
        }

    @Test
    fun anSmsWhoseSenderIsNoLongerBlockedIsInTheInbox() =
        runBlocking {
            val first = world.message(1)
            world.block(1)
            assertEquals(ImportEnd.FINISHED, sync.import.run())
            replaceSender(first, 2)

            beforeAndAfterSync {
                assertEquals(mapOf(MessagePlace.INBOX to listOf(1L)), places())
                assertEquals(listOf(1L), world.chat(2))
            }
        }

    @Test
    fun aPictureMessageWithARecipientWrittenLaterIsInTheChatThatIsShown() =
        runBlocking {
            imported(picture(FROM_FIRST))
            sync.store.replace(MessageRef(MessageKind.MMS, 1), picture(FROM_FIRST, TO_SECOND))

            beforeAndAfterSync {
                val key = chatsShown().single()
                assertEquals(true, isGroupKey(key))
                assertEquals(listOf(1L), messagesOf(key))
                assertEquals(emptyList<Long>(), messagesOf(world.key(1)))
            }

            assertEquals(chatsShown().single(), sync.rowOf(MessageRef(MessageKind.MMS, 1)).chatKey)
        }

    @Test
    fun aPictureMessageWhoseSenderIsNowBlockedIsInBlockedAndNowhereElse() =
        runBlocking {
            world.block(2)
            imported(picture(FROM_FIRST))
            sync.store.replace(MessageRef(MessageKind.MMS, 1), picture(Party(PartyRole.FROM, phoneSender(2))))

            beforeAndAfterSync { assertEquals(mapOf(MessagePlace.BLOCKED to listOf(1L)), places()) }
        }

    private fun isGroupKey(key: String) = "\n" in key

    @Test
    fun searchShowsNoChatARecentPictureMessageIsNoLongerIn() =
        runBlocking {
            imported(picture(FROM_FIRST))
            sync.store.replace(MessageRef(MessageKind.MMS, 1), picture(Party(PartyRole.FROM, phoneSender(2))))

            val search = StoredSearchRepository(sync.databases, sync.store, sync.phone, { OwnNumbers() })
            val before = search.search("caption", SearchFilter(), null, 10).messages
            assertEquals(PassEnd.CLEAN, sync.sync.onStoreChanged())
            val after = search.search("caption", SearchFilter(), null, 10).messages

            assertEquals(emptyList<String>(), before.map { it.chatKey }.filter { it == world.key(1) })
            assertEquals(listOf(world.key(2)), after.map { it.chatKey })
        }

    @Test
    fun archivingTakesInAMessageWhoseIdWasGivenToAnotherOfThisChat() =
        runBlocking {
            world.message(1, 2)
            world.message(2, 1)
            assertEquals(ImportEnd.FINISHED, sync.import.run())
            sync.phone.now = MADE_UP_TIME + 600_000
            world.reuse(2, 2)
            assertEquals(listOf(2L, 1L), world.chat(2))

            world.archive(2)

            beforeAndAfterSync {
                assertEquals(mapOf(MessagePlace.ARCHIVE to listOf(2L)), places())
                assertEquals(listOf(2L, 1L), world.chat(2))
            }
            check(sync.decisions.setArchived(world.key(2), false).outcome == DecisionOutcome.DONE)
            sync.catchUp.run()
            assertEquals(mapOf(MessagePlace.INBOX to listOf(2L)), places())
            assertEquals(listOf(null, null), listOf(1L, 2L).map { sync.noteAt(world.ref(it))?.archivedAt })
        }

    @Test
    fun aSpamMarkOfAChatTakesInAMessageWhoseSenderChangedInTheSameThread() =
        runBlocking {
            val first = world.message(1)
            assertEquals(ImportEnd.FINISHED, sync.import.run())
            replaceSender(first, 2)

            world.spam(2)

            beforeAndAfterSync { assertEquals(mapOf(MessagePlace.SPAM to listOf(1L)), places()) }
        }

    @Test
    fun archivingAChatLeavesAMessageThatHasGoneToAnotherChatAlone() =
        runBlocking {
            world.message(1, 1)
            val moved = world.message(2, 1)
            assertEquals(ImportEnd.FINISHED, sync.import.run())
            sync.store.replace(moved.ref, storedSms(2, phoneSender(2), moved.body, moved.dateMs, threadId = 1))

            world.archive(1)

            assertEquals(null, sync.noteAt(moved.ref)?.archivedAt)
            assertEquals(listOf(2L), world.chats())
        }
}
