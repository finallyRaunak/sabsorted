// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.KeyMaker
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.UNKNOWN_CHAT
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.ImportEnd
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val HEADER = "AX-MADEUP-S"
private const val OTHERS = 20

/** What opening one chat reads while messages have no row: its own messages whole, and no other. */
private const val LATE_SENT = MADE_UP_TIME + 30_000_000L

class ListMissingRowsTest {
    @get:Rule val sync = SyncWorld()

    private val world by lazy { ListWorld(sync) }
    private val store get() = sync.store

    private fun add(message: StoredMessage) = message.also { store.add(it) }

    private fun sms(
        id: Long,
        address: String?,
        subId: Int? = null,
    ) = add(storedSms(id = id, address = address, dateMs = MADE_UP_TIME + id, subId = subId, threadId = id))

    private fun mms(
        id: Long,
        vararg addresses: String,
    ) = add(
        storedMms(
            id = id,
            parties =
                addresses.mapIndexed { at, address ->
                    Party(if (at == 0) PartyRole.FROM else PartyRole.TO, address)
                },
            dateMs = MADE_UP_TIME + id,
        ),
    )

    // Messages 1 to 3 are of sender 1, among twenty of other chats.
    private fun chatAmongOthers() =
        (1L..OTHERS + 3L).map { id -> world.message(id, sender = if (id <= 3) 1 else 2 + (id % 5).toInt()) }

    private fun national(sender: Int) = phoneSender(sender).filter(Char::isDigit).takeLast(10)

    private fun keyOf(
        address: String,
        country: String = "IN",
    ) = checkNotNull(KeyMaker(world.sync.phone, OwnNumbers()).senderKey(address, country)).value

    /** The ids of the chat of [key], by kind, and how many messages were read whole for them. */
    private suspend fun open(key: String): Pair<List<Long>, Int> {
        store.messagesRead = 0
        val found =
            world
                .repository()
                .chat(key)
                .all(30)
                .map { it.handle.ref.id }
        return found.sorted() to store.messagesRead
    }

    @Test
    fun aChatWithNoRowReadsOnlyItsOwnMessagesWhole() =
        runBlocking {
            chatAmongOthers()

            assertEquals(listOf(1L, 2L, 3L) to 3, open(world.key(1)))
        }

    @Test
    fun aChatWithHalfTheRowsReadsOnlyItsOwnMessagesWhole() =
        runBlocking {
            val all = chatAmongOthers()
            world.index(*all.filter { it.ref.id % 2 == 0L }.toTypedArray())

            assertEquals(listOf(1L, 2L, 3L) to 3, open(world.key(1)))
        }

    @Test
    fun aChatWithEveryRowAsksForNoParties() =
        runBlocking {
            world.index(*chatAmongOthers().toTypedArray())
            store.partiesRead = 0

            assertEquals(listOf(1L, 2L, 3L) to 3, open(world.key(1)))
            assertEquals(0, store.partiesRead)
        }

    @Test
    fun aChatReadsOnlyItsOwnAfterTheIndexWasLost() =
        runBlocking {
            chatAmongOthers()
            world.derivedThere = false

            assertEquals(listOf(1L, 2L, 3L) to 3, open(world.key(1)))
        }

    @Test
    fun aNumberWithAndWithoutItsCountryCodeIsOneChat() =
        runBlocking {
            world.sync.phone.countries = mapOf(1 to "IN")
            sms(1, phoneSender(1))
            sms(2, national(1), subId = 1)
            // With no country known the key is made with India.
            sms(3, national(1))
            sms(4, national(2), subId = 1)

            assertEquals(listOf(1L, 2L, 3L) to 3, open(world.key(1)))
        }

    @Test
    fun aBusinessHeaderAndNoSenderHaveTheirOwnChats() =
        runBlocking {
            sms(1, HEADER)
            sms(2, " ${HEADER.lowercase()} ")
            sms(3, null)
            sms(4, phoneSender(1))

            assertEquals(listOf(1L, 2L) to 2, open("BUSINESS_HEADER:$HEADER"))
            assertEquals(listOf(3L) to 1, open(UNKNOWN_CHAT))
        }

    @Test
    fun aGroupPictureMessageIsOfItsGroupOnly() =
        runBlocking {
            mms(1, phoneSender(1), phoneSender(2))
            mms(2, phoneSender(1))
            mms(3, phoneSender(3), phoneSender(2))
            val group = listOf(phoneSender(1), phoneSender(2)).map(::keyOf).sorted().joinToString("\n")

            assertEquals(listOf(1L) to 1, open(group))
            assertEquals(listOf(2L) to 1, open(world.key(1)))
        }

    @Test
    fun aPictureMessageWithNoAddressReadIsReadWholeAndNotLeftOut() =
        runBlocking {
            mms(1)

            assertEquals(listOf(1L) to 1, open(UNKNOWN_CHAT))
        }

    @Test
    fun aMessageWithACountryNotedIsOfTheChatOfThatCountry() =
        runBlocking {
            val noted = sms(1, national(1))
            sms(2, national(2))
            sync.user.dao().insertNote(
                MessageDecisionRow(
                    kind = noted.ref.kind,
                    providerId = 1,
                    fingerprint = "made-up",
                    exactPrint = printsOf(noted, OwnNumbers()).exact,
                    recipe = 1,
                    dateMs = noted.dateMs,
                    country = "GB",
                    changeSeq = 1,
                ),
            )

            assertEquals(listOf(1L) to 1, open(keyOf(national(1), "GB")))
            assertEquals(emptyList<Long>() to 0, open(keyOf(national(2), "GB")))
        }

    @Test
    fun aFailedLightReadReadsEveryMessageWholeAndLeavesNoneOut() =
        runBlocking {
            chatAmongOthers()
            store.onCall = { if (it == "readParties") store.failNext = 1 }

            assertEquals(listOf(1L, 2L, 3L) to OTHERS + 3, open(world.key(1)))
        }

    @Test
    fun aMessageLeftOutOfTheLightReadIsReadWhole() =
        runBlocking {
            chatAmongOthers()
            store.withoutParties = setOf(world.ref(2), world.ref(10))

            assertEquals(listOf(1L, 2L, 3L) to 4, open(world.key(1)))
        }

    @Test
    fun aMessageThatChangedChatAfterTheLightReadIsNotShownInTheOldOne() =
        runBlocking {
            chatAmongOthers()
            store.onCall = { if (it == "read") world.reuse(2, sender = 9) }

            assertEquals(listOf(1L, 3L), open(world.key(1)).first)
        }

    private suspend fun noted(
        message: StoredMessage,
        exactPrint: String = printsOf(message, OwnNumbers()).exact,
        markedSpamAt: Long? = null,
        archivedAt: Long? = null,
    ) = sync.user.dao().insertNote(
        MessageDecisionRow(
            kind = message.ref.kind,
            providerId = message.ref.id,
            fingerprint = "made-up-${message.ref.id}",
            exactPrint = exactPrint,
            recipe = 1,
            dateMs = message.dateMs,
            markedSpamAt = markedSpamAt,
            archivedAt = archivedAt,
            changeSeq = 1,
        ),
    )

    private suspend fun list(place: MessagePlace): Pair<List<Long>, Int> {
        store.messagesRead = 0
        val found =
            world
                .repository()
                .chats(place)
                .all(30)
                .map { it.newest.handle.ref.id }
        return found to store.messagesRead
    }

    @Test
    fun theInboxReadsTheNewestMessageOfEachChatOnly() =
        runBlocking {
            chatAmongOthers()

            assertEquals(listOf(23L, 22L, 21L, 20L, 19L, 3L) to 6, list(MessagePlace.INBOX))
            assertEquals(emptyList<Long>() to 0, list(MessagePlace.ARCHIVE))
        }

    @Test
    fun aMarkOfAnotherMessageLeavesNoMessageOut() =
        runBlocking {
            val all = chatAmongOthers()
            // The newest of chat 1 has a mark of its own. The mark at the one before it is of another message.
            noted(all[2], markedSpamAt = 1)
            noted(all[1], exactPrint = "of-another", markedSpamAt = 1)

            assertEquals(listOf(1L, 2L) to 3, open(world.key(1)))
            assertEquals(listOf(23L, 22L, 21L, 20L, 19L, 2L), list(MessagePlace.INBOX).first)
        }

    @Test
    fun anArchivedMessageSettlesItsChatByTheNewestOne() =
        runBlocking {
            val all = chatAmongOthers()
            all.take(3).forEach { noted(it, archivedAt = 1) }

            assertEquals(listOf(3L) to 1, list(MessagePlace.ARCHIVE))
            assertEquals(listOf(23L, 22L, 21L, 20L, 19L), list(MessagePlace.INBOX).first)
        }

    @Test
    fun aChatStaysListedWhenItsNewestGoesAfterTheLightRead() =
        runBlocking {
            chatAmongOthers()
            store.onCall = { if (it == "read") store.remove(world.ref(3)) }

            assertEquals(listOf(23L, 22L, 21L, 20L, 19L, 2L), list(MessagePlace.INBOX).first)
        }

    @Test
    fun aChatStaysListedWhenItsNewestIsGivenToAnotherAfterTheLightRead() =
        runBlocking {
            chatAmongOthers()
            store.onCall = { if (it == "read") world.reuse(3, sender = 9) }

            assertEquals(listOf(23L, 22L, 21L, 20L, 19L, 3L, 2L), list(MessagePlace.INBOX).first)
        }

    private suspend fun listedIn(
        place: MessagePlace,
        limit: Int,
    ) = world.chats(place, limit = limit)

    // One archived, 499 of another chat, and one more of the first chat that arrived long before them.
    private suspend fun archivedChatWithAMessageSentLater(sentMs: Long): List<List<Long>> {
        sync.phone.now = MADE_UP_TIME + 200_000_000L
        world.index(world.message(1, 1))
        world.archive(1)
        (2L..500L).forEach { world.message(it, 2) }
        world.message(501, 1, dateMs = MADE_UP_TIME - 172_800_000L, dateSentMs = sentMs)

        suspend fun lists() =
            listOf(1, 100).flatMap { limit ->
                listOf(MessagePlace.INBOX, MessagePlace.ARCHIVE).map { listedIn(it, limit) }
            }
        val before = lists()
        assertEquals(ImportEnd.FINISHED, sync.import.run())
        assertEquals("after the import", before, lists())
        return before
    }

    @Test
    fun aMessageWithoutARowListedByItsSendingTimeBringsItsChatOutOfArchive() =
        runBlocking {
            val lists = archivedChatWithAMessageSentLater(sentMs = MADE_UP_TIME + 40_000_000L)

            val inbox = listOf(501L, 500L)
            assertEquals(listOf(inbox, emptyList(), inbox, emptyList()), lists)
        }

    @Test
    fun aMessageWithoutARowSentBeforeTheArchivedOneLeavesItsChatInArchive() =
        runBlocking {
            val lists = archivedChatWithAMessageSentLater(sentMs = MADE_UP_TIME - 1_000L)

            assertEquals(listOf(listOf(500L), listOf(1L), listOf(500L), listOf(1L)), lists)
        }

    @Test
    fun aRefusedQueryLeavesAChatOfRowedMessagesInOnePlace() =
        runBlocking {
            sync.phone.now = MADE_UP_TIME + 259_200_000L
            world.message(1, 1)
            (2L..500L).forEach { world.message(it, 2) }
            assertEquals(ImportEnd.FINISHED, sync.import.run())
            world.archive(1)
            world.index(world.message(501, 1, dateMs = MADE_UP_TIME - 172_800_000L, dateSentMs = LATE_SENT))

            val inbox = listedIn(MessagePlace.INBOX, 100)
            sync.store.onCall = { if (it == "sentLater") sync.store.failNext = 1 }
            val archive = listedIn(MessagePlace.ARCHIVE, 100)

            assertEquals(listOf(501L, 500L) to emptyList<Long>(), inbox to archive)
        }

    @Test
    fun theMessagesSentLaterAreAskedForInPagesOnceForAllListsOfOneReading() =
        runBlocking<Unit> {
            sync.phone.now = MADE_UP_TIME + 200_000_000L
            (1L..1_200L).forEach {
                world.message(it, 1, dateMs = MADE_UP_TIME - 172_800_000L + it, dateSentMs = MADE_UP_TIME + it)
            }
            var asked = 0
            sync.store.onCall = { if (it == "sentLater") asked++ }
            val repository = world.repository()
            val watching = launch(start = CoroutineStart.UNDISPATCHED) { repository.changes().collect {} }

            repository.chats(MessagePlace.INBOX).next(10)
            val first = asked
            repository.chats(MessagePlace.ARCHIVE).next(10)
            repository.chat(world.key(1)).next(10)

            // Three pages of SMS and the empty one after them, and one of picture messages.
            assertEquals(5 to 5, first to asked)
            assertTrue(sync.store.maxPageAsked <= 500)
            watching.cancelAndJoin()
        }

    // Chat 1 has two messages listed at one time, one of them sent long after it arrived, and the archived one.
    @Test
    fun aMessageSentLaterAtTheTimeWhereABatchEndsDoesNotPassTheOnesOfThatTime() =
        runBlocking {
            sync.phone.now = MADE_UP_TIME + 259_200_000L
            (10L..108L).forEach { world.message(it, 2, dateMs = LATE_SENT + it) }
            world.message(3, 2, dateMs = LATE_SENT)
            world.message(2, 1, dateMs = LATE_SENT)
            world.archive(1)
            world.message(1, 1, dateMs = LATE_SENT - 172_800_000L, dateSentMs = LATE_SENT)

            val inbox = listedIn(MessagePlace.INBOX, 100)
            val archive = listedIn(MessagePlace.ARCHIVE, 100)

            assertEquals(listOf(108L) to listOf(2L), inbox to archive)
        }

    @Test
    fun ofTwoWithoutARowListedAtOneTimeAChatShowsTheOneTheListsPutFirst() =
        runBlocking {
            sync.phone.now = MADE_UP_TIME + 259_200_000L
            world.message(1, 1, dateMs = LATE_SENT)
            world.message(2, 1, dateMs = LATE_SENT - 172_800_000L, dateSentMs = LATE_SENT)

            assertEquals(listOf(2L), world.chats())
        }

    // Lists of one repository while the store's changes are watched, with [change] made and not yet announced.
    private fun watched(
        key: String,
        change: () -> Unit,
    ): Pair<List<Long>, List<Long>> =
        runBlocking {
            val repository = world.repository()
            val watching = launch(start = CoroutineStart.UNDISPATCHED) { repository.changes().collect {} }

            suspend fun open() =
                repository
                    .chat(key)
                    .all(30)
                    .map { it.handle.ref.id }
                    .sorted()
            val before = open()
            change()
            val after = open()
            watching.cancel()
            before to after
        }

    // Android writes the addresses of a picture message after its row, and need not say when.
    @Test
    fun anAddressWrittenAfterOneListIsSeenByTheNext() {
        mms(1, phoneSender(1))
        val group = listOf(phoneSender(1), phoneSender(2)).map(::keyOf).sorted().joinToString("\n")

        val (before, after) =
            watched(group) {
                val whole = listOf(Party(PartyRole.FROM, phoneSender(1)), Party(PartyRole.TO, phoneSender(2)))
                store.replaceUnannounced(
                    MessageRef(MessageKind.MMS, 1),
                    storedMms(id = 1, parties = whole, dateMs = MADE_UP_TIME + 1),
                )
            }

        assertEquals(emptyList<Long>() to listOf(1L), before to after)
    }

    @Test
    fun anIdGivenToAnotherMessageBeforeItIsAnnouncedIsNotToldByTheOldOne() {
        chatAmongOthers()

        val (_, after) =
            watched(world.key(1)) {
                val another =
                    storedSms(id = 10, address = phoneSender(1), dateMs = MADE_UP_TIME + 600_000, threadId = 2)
                store.replaceUnannounced(world.ref(10), another)
            }

        assertEquals(listOf(1L, 2L, 3L, 10L), after)
    }
}
