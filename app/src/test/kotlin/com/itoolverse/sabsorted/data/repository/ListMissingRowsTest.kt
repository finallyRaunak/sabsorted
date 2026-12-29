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
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.SyncWorld
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private const val HEADER = "AX-MADEUP-S"
private const val OTHERS = 20

/** What opening one chat reads while messages have no row: its own messages whole, and no other. */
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
    fun theLightReadIsKeptWhileChangesAreWatchedAndDroppedWithAChange() =
        runBlocking {
            chatAmongOthers()
            val repository = world.repository()
            val watching = launch(start = CoroutineStart.UNDISPATCHED) { repository.changes().collect {} }

            suspend fun open() =
                repository
                    .chat(world.key(1))
                    .all(30)
                    .map { it.handle.ref.id }
                    .sorted()
            open()
            store.partiesRead = 0

            assertEquals(listOf(1L, 2L, 3L), open())
            assertEquals(0, store.partiesRead)

            world.reuse(10, sender = 1)
            yield()

            assertEquals(listOf(1L, 2L, 3L, 10L), open())
            watching.cancel()
        }
}
