// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import androidx.room3.withWriteTransaction
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.TestDatabases
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.partyMarkOf
import com.itoolverse.sabsorted.data.store.HighestIds
import com.itoolverse.sabsorted.data.store.MessageStore
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.data.store.StubPage
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.user.DbInfoRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val MESSAGES = 50_000L
private const val PAGE = 500
private const val IN_CHAT = 30L
private const val EVERY = MESSAGES / IN_CHAT

/** 50,000 messages of a made-up store that counts what is asked of it. Message [MESSAGES] is the newest. */
private class CountingStore(
    private val messages: List<StoredMessage>,
) : MessageStore by FakeMessageStore() {
    var headPages = 0
    var datePages = 0
    var reads = 0
    var messagesRead = 0

    private fun stubOf(message: StoredMessage) =
        MessageStub(
            message.ref,
            message.dateMs,
            message.box,
            message.isRead,
            message.threadId,
            partyMarkOf(message.parties),
        )

    override suspend fun stubs(
        kind: MessageKind,
        afterId: Long,
        limit: Int,
    ): StoreAnswer<List<MessageStub>> {
        headPages++
        if (kind != MessageKind.SMS) return StoreAnswer.Rows(emptyList())
        val from = afterId.coerceAtLeast(0).toInt()
        return StoreAnswer.Rows(messages.subList(from, minOf(from + limit, messages.size)).map(::stubOf))
    }

    override suspend fun newestStubs(
        after: StorePosition,
        limit: Int,
    ): StoreAnswer<StubPage> {
        datePages++
        val end = after.sms?.let { it.id.toInt() - 1 } ?: messages.size
        val page = messages.subList(maxOf(end - limit, 0), end).asReversed()
        val last = page.lastOrNull()?.let { StorePosition.At(it.dateMs, it.ref.id) }
        return StoreAnswer.Rows(StubPage(page.map(::stubOf), StorePosition(sms = last), end <= limit))
    }

    override suspend fun read(refs: Collection<MessageRef>): StoreAnswer<List<StoredMessage>> {
        reads++
        messagesRead += refs.size
        return StoreAnswer.Rows(refs.map { messages[it.id.toInt() - 1] })
    }

    override suspend fun highestIds() = StoreAnswer.Rows(HighestIds(messages.size.toLong(), 0))

    override fun changes() = emptyFlow<Unit>()
}

/** What each list asks of the store and the databases, as fixed upper limits. */
class ListCostTest {
    @get:Rule val databases = TestDatabases()

    private var derivedCalls = 0
    private var userCalls = 0

    // One message in every [EVERY] is of the chat asked for; the others are of 20 other chats.
    private val messages =
        (1..MESSAGES).map { id ->
            val sender = if (id % EVERY == 0L) 1 else 2 + (id % 20).toInt()
            storedSms(
                id = id,
                address = phoneSender(sender),
                body = "Made-up note $id.",
                dateMs = MADE_UP_TIME + id,
                threadId = sender.toLong(),
            )
        }
    private val store = CountingStore(messages)

    private fun key(sender: Int) = "PHONE_NUMBER:${phoneSender(sender).replace(" ", "")}"

    private val repository by lazy {
        StoredMessageRepository(
            databases =
                object : OpenDatabases({ databases.user }, { databases.derived }) {
                    override suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? {
                        derivedCalls++
                        return super.derived(work)
                    }

                    override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? {
                        userCalls++
                        return super.user(work)
                    }
                },
            store = store,
            sims = FakePhone(),
            formatter = FakePhone(),
            countries = Countries(FakePhoneState(), FakePhone()),
            ownNumbers = { OwnNumbers() },
            observed = emptyList(),
            importProgress = flowOf(ImportProgress.Finished),
        )
    }

    private suspend fun fill() {
        databases.user.dao().putInfo(DbInfoRow(1, "made-up-generation", 1, null, null))
        databases.derived.dao().putState(SyncKey.GENERATION_ID, "made-up-generation")
        databases.derived.withWriteTransaction {
            messages.forEach { message ->
                val id = message.ref.id
                val sender = checkNotNull(message.threadId).toInt()
                databases.derived.dao().insertRow(
                    messageRow(
                        providerId = id,
                        chatKey = key(sender),
                        senderKey = key(sender),
                        listDateMs = message.dateMs,
                        exactPrint = printsOf(message, OwnNumbers()).exact,
                        threadId = message.threadId,
                        ruleCategory = if (id == MESSAGES - 2) Category.MONEY else Category.GENERAL,
                    ),
                )
            }
        }
        listOf(MESSAGES to "bin", MESSAGES - 1 to "star").forEach { (id, mark) ->
            val message = messages[id.toInt() - 1]
            databases.user.dao().insertNote(
                MessageDecisionRow(
                    kind = MessageKind.SMS,
                    providerId = id,
                    fingerprint = "made-up-$id",
                    exactPrint = printsOf(message, OwnNumbers()).exact,
                    recipe = 1,
                    dateMs = message.dateMs,
                    binAt = 1L.takeIf { mark == "bin" },
                    starredAt = 1L.takeIf { mark == "star" },
                    changeSeq = 1,
                ),
            )
        }
    }

    private fun reset() {
        store.headPages = 0
        store.datePages = 0
        store.reads = 0
        store.messagesRead = 0
        derivedCalls = 0
        userCalls = 0
    }

    private fun assertAtMost(
        case: String,
        limit: Int,
        actual: Int,
    ) = assertTrue("$case: $actual, at most $limit", actual <= limit)

    @Suppress("LongParameterList") // One limit for each thing counted.
    private suspend fun <T> firstPage(
        case: String,
        pager: Pager<T>,
        expected: Int,
        heads: Int = 0,
        dates: Int = 0,
        reads: Int = 1,
        messages: Int,
        derived: Int,
        user: Int,
    ) {
        reset()
        assertEquals(case, expected, pager.next(IN_CHAT.toInt()).size)
        assertAtMost("$case, pages of heads", heads, store.headPages)
        assertAtMost("$case, pages by date", dates, store.datePages)
        assertAtMost("$case, reads", reads, store.reads)
        assertAtMost("$case, messages read", messages, store.messagesRead)
        assertAtMost("$case, index", derived, derivedCalls)
        assertAtMost("$case, decisions", user, userCalls)
    }

    @Test
    fun eachListAsksAFixedAmountOfTheStoreAndTheDatabases() =
        runBlocking {
            fill()
            val heads = (MESSAGES / PAGE).toInt() + 2
            val chat = IN_CHAT.toInt()

            firstPage(
                "one chat of 30",
                repository.chat(key(1)),
                expected = chat,
                heads = heads,
                messages = chat,
                derived = heads + 10,
                user = 4,
            )
            firstPage(
                "all",
                repository.chats(MessagePlace.INBOX),
                expected = 21,
                dates = 20,
                reads = 20,
                messages = 2_000,
                derived = 45,
                user = 45,
            )
            firstPage("bin", repository.chats(MessagePlace.BIN), expected = 1, messages = 1, derived = 5, user = 5)
            firstPage("starred", repository.starred(), expected = 1, messages = 1, derived = 5, user = 5)
            val pages = (MESSAGES / PAGE).toInt()
            listOf(MessagePlace.ARCHIVE, MessagePlace.SPAM, MessagePlace.BLOCKED).forEach { place ->
                firstPage(
                    "$place",
                    repository.chats(place),
                    expected = 0,
                    heads = heads,
                    // The one with a hiding note that is not of this place is checked against its text.
                    reads = 1,
                    messages = 1,
                    derived = 2 * pages + 5,
                    user = pages + 6,
                )
            }
            firstPage(
                "a category tab",
                repository.chats(MessagePlace.INBOX, Category.MONEY),
                expected = 1,
                heads = heads,
                // And the binned one, checked against its text.
                messages = 2,
                derived = 45,
                user = 25,
            )
        }
}
