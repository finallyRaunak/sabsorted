// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.Reason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** What a message shows and where it is listed, by its row and the decisions of now. */
class StoreOverlayTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }

    private suspend fun shown(sender: Int = 1) = world.repository().chat(world.key(sender)).all(10)

    private fun rule(
        type: SpamRuleType,
        value: String,
    ) = SpamRuleRow(ruleType = type, value = value, createdAt = 1, removedAt = null, changeSeq = 1)

    @Test
    fun aMessageWithoutARowShowsItsTextAndNoCategory() =
        runBlocking {
            val message = world.message(1)

            val shown = shown().single()

            assertEquals(message.body, shown.body)
            assertEquals(message.sender, shown.sender)
            assertEquals(sync.exactOf(message), shown.handle.exactPrint)
            assertNull(shown.category)
            assertEquals(MessagePlace.INBOX, shown.place)
        }

    @Test
    fun aPictureMessageShowsItsWords() =
        runBlocking {
            val parts = listOf(filePart(0, "made-up-hash"), textPart(1, "A made-up caption."))
            sync.store.add(storedMms(subject = "Made-up subject", parts = parts))

            val shown =
                world
                    .repository()
                    .chats(MessagePlace.INBOX)
                    .next(1)
                    .single()

            assertEquals("Made-up subject\nA made-up caption.", shown.newest.body)
        }

    @Test
    fun aNoteThatNamesNoMessageHidesNothing() =
        runBlocking {
            val message = world.message(1)
            sync.addNote(message, providerId = null) { it.copy(binAt = 1) }

            assertEquals(1, shown().size)
        }

    @Test
    fun aSpamRuleDoesNotHideAMessageThatIsNotSortedYet() =
        runBlocking {
            world.message(1)
            sync.user.dao().upsertSpamRule(
                rule(SpamRuleType.SENDER, world.key(1)),
            )

            assertEquals(MessagePlace.INBOX, shown().single().place)
        }

    @Test
    fun aDecisionThatTheIndexDoesNotHoldYetCountsBothWays() =
        runBlocking {
            val binned = world.message(1)
            val restored = world.message(2)
            world.index(binned, restored)
            world.bin(restored)
            sync.decisions.moveToBin(listOf(sync.handle(binned)))
            sync.decisions.takeOutOfBin(listOf(sync.handle(restored)))

            assertEquals(listOf(2L), world.chat(1))
            assertEquals(listOf(1L), world.chats(MessagePlace.BIN))
        }

    @Test
    fun aRowOfTheSameTimeButOfAnotherMessageHidesAndTagsNothing() =
        runBlocking {
            val message = world.message(1)
            world.index(message)
            val row = sync.rowOf(message.ref)
            sync.derived.dao().updatePlacement(row.rowId, Category.MONEY, null, MessagePlace.SPAM, "")
            world.userThere = false
            sync.store.replace(message.ref, storedSms(dateMs = message.dateMs))

            val shown = shown(sender = 1).single()

            assertEquals(MessagePlace.INBOX, shown.place)
            assertNull(shown.category)
        }

    @Test
    fun aWordRuleNumberOfAnEarlierDecisionsFileCatchesNothing() =
        runBlocking {
            val message = world.message(1)
            world.index(message)
            val row = sync.rowOf(message.ref)
            val caught =
                messageRow(
                    providerId = 1,
                    rowId = row.rowId,
                    chatKey = row.chatKey,
                    senderKey = row.senderKey,
                    listDateMs = row.listDateMs,
                    exactPrint = row.exactPrint,
                    wordRuleIds = "1,",
                )
            sync.derived.dao().updateRow(caught)
            sync.user.dao().upsertSpamRule(
                rule(SpamRuleType.WORDS, "made"),
            )
            val spam = world.repository().chats(MessagePlace.SPAM).next(1)
            assertEquals(Reason.USER_SPAM_RULE, spam.single().newest.reason)

            sync.user.dao().putInfo(checkNotNull(sync.user.dao().info()).copy(generationId = "another-made-up"))

            assertEquals(MessagePlace.INBOX, shown().single().place)
        }
}
