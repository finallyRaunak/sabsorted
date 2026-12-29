// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.SpamRuleRow
import com.itoolverse.sabsorted.data.user.SpamRuleType
import com.itoolverse.sabsorted.parser.Category
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

private val HIDDEN = listOf(MessagePlace.BIN, MessagePlace.ARCHIVE, MessagePlace.SPAM, MessagePlace.BLOCKED)

/** Lists that cannot be worked out, and rows that no longer count. */
class ListFailureTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }

    private fun assertUnavailable(pager: Pager<*>) {
        repeat(2) { assertThrows(ListUnavailable::class.java) { runBlocking { pager.next(10) } } }
    }

    @Test
    fun aHiddenPlaceThatCannotBeWorkedOutIsNeverShownAsEmpty() {
        runBlocking {
            world.message(1, sender = 1)
            world.message(2, sender = 2)
            world.bin(world.message(3, sender = 3))
        }
        world.userThere = false

        listOf(false, true).forEach { indexThere ->
            world.derivedThere = indexThere
            HIDDEN.forEach { assertUnavailable(world.repository().chats(it)) }
        }
    }

    @Test
    fun aHiddenPlaceIsNotShownShortWhileTheDecisionsAndPartOfTheIndexAreMissing() {
        runBlocking {
            world.index(world.message(1, sender = 1))
            val second = world.message(2, sender = 2)
            world.index(second)
            world.bin(second)
            world.message(3, sender = 3)
        }
        world.userThere = false

        assertUnavailable(world.repository().chats(MessagePlace.BIN))

        runBlocking { sync.derived.dao().putState(SyncKey.IMPORT_FINISHED, "1") }
        assertEquals(listOf(2L), runBlocking { world.chats(MessagePlace.BIN) })
    }

    @Test
    fun aCategoryTabWithoutTheIndexIsNeverShownAsEmpty() {
        runBlocking { world.index(world.message(1)) }
        world.derivedThere = false

        assertUnavailable(world.repository().chats(MessagePlace.INBOX, Category.MONEY))
    }

    @Test
    fun aMessageUnderTheIdOfAnotherSendersMessageShowsInItsOwnChatAndInBlocked() =
        runBlocking {
            world.index(world.message(1, sender = 1))
            world.reuse(1, sender = 2)

            assertEquals(listOf(1L), world.chat(2))
            assertEquals(emptyList<Long>(), world.chat(1))

            world.block(2)
            sync.catchUp.run()

            assertEquals(listOf(1L), world.chats(MessagePlace.BLOCKED))
            assertEquals(emptyList<Long>(), world.chats())
        }

    @Test
    fun aRowOfAMessageThatIsInAnotherBoxNowDoesNotCount() =
        runBlocking {
            val message = world.message(1, box = MessageBox.OUTBOX)
            world.index(message)
            sync.derived.dao().updatePlacement(sync.rowOf(message.ref).rowId, null, null, MessagePlace.SPAM, "")
            world.userThere = false
            sync.store.replace(
                message.ref,
                storedSms(
                    address = message.parties.single().address,
                    body = message.body,
                    dateMs = message.dateMs,
                    box = MessageBox.FAILED,
                    threadId = message.threadId,
                ),
            )

            assertEquals(listOf(1L), world.chat(1))
        }

    @Test
    fun aCallThatIsCancelledLosesNothing() =
        runBlocking {
            (1L..6L).forEach { world.message(it, sender = it.toInt()) }
            val pager = world.repository(ListReading(pageSize = 2, listPageSize = 2)).chats(MessagePlace.INBOX)
            var reads = 0
            sync.store.onCall = { if (it == "newestStubs" && ++reads == 2) throw CancellationException("made up") }

            assertThrows(CancellationException::class.java) { runBlocking { pager.next(6) } }

            assertEquals(listOf(6L, 5L, 4L, 3L, 2L, 1L), pager.all(6).map { it.newest.handle.ref.id })
        }

    @Test
    fun decisionsThatStopBeingReadableInTheMiddleOfAListAreAFailure() =
        runBlocking {
            world.message(1)
            world.message(2)
            world.bin(world.message(3))
            val pager = world.repository(ListReading(pageSize = 1, listPageSize = 1)).chat(world.key(1))
            assertEquals(1, pager.next(1).size)

            world.userThere = false

            assertThrows(ListUnavailable::class.java) { runBlocking { pager.next(5) } }
            world.userThere = true
            assertEquals(listOf(1L), pager.all(5).map { it.handle.ref.id })
        }

    @Test
    fun aKeyMadeWithACountryAssumedIsNotActedOnUntilTheRowsArePlacedForTheSimsThereAreNow() =
        runBlocking {
            val message = world.message(1)
            world.index(message)
            val row = sync.rowOf(message.ref)
            sync.derived.dao().updateRow(
                messageRow(
                    providerId = 1,
                    rowId = row.rowId,
                    chatKey = row.chatKey,
                    senderKey = row.senderKey,
                    listDateMs = row.listDateMs,
                    exactPrint = row.exactPrint,
                    threadId = row.threadId,
                    keyAssumed = true,
                ),
            )
            sync.derived.dao().putState(SyncKey.ANY_ABROAD, "true")
            sync.user.dao().upsertSpamRule(
                SpamRuleRow(0, SpamRuleType.SENDER, world.key(1), createdAt = 1, removedAt = null, changeSeq = 1),
            )

            assertEquals(listOf(1L), world.chats())
        }
}
