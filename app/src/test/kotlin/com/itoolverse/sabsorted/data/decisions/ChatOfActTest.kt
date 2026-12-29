// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.decisions

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.MessageStub
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.repository.MessageHandle
import com.itoolverse.sabsorted.data.store.StoreAnswer
import com.itoolverse.sabsorted.data.store.StorePosition
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

private const val WORLDS = 60
private const val OWN = 9

/**
 * The messages of a chat, as an act takes them, are those that reading every message that could be in it gives:
 * with rows missing, stale or of another chat, ids used again, numbers with and without a country code, two SIM
 * countries, noted countries, group picture messages, own numbers, and light reads that fail.
 */
class ChatOfActTest {
    @get:Rule val world = DecisionWorld()

    private fun national(sender: Int) = phoneSender(sender).filter(Char::isDigit).takeLast(10)

    private fun address(random: Random): String? {
        val sender = 1 + random.nextInt(3)
        return when (random.nextInt(6)) {
            0 -> national(sender)
            1 -> "+44" + national(sender)
            2 -> "AX-MADEUP-S"
            3 -> null
            else -> phoneSender(sender)
        }
    }

    private fun message(
        id: Long,
        random: Random,
    ): StoredMessage {
        val boxes = listOf(MessageBox.INBOX, MessageBox.INBOX, MessageBox.SENT, MessageBox.DRAFT)
        val box = boxes[random.nextInt(boxes.size)]
        val date = MADE_UP_TIME + random.nextLong(40)
        if (random.nextInt(4) > 0) {
            val subId = random.nextInt(3).takeIf { it > 0 }
            return storedSms(id = id, address = address(random), dateMs = date, box = box, subId = subId)
        }
        val named = List(random.nextInt(3)) { address(random) }.filterNotNull()
        val own = listOf(phoneSender(OWN)).filter { random.nextBoolean() }
        val parties =
            (named + own).mapIndexed { at, one -> Party(if (at == 0) PartyRole.FROM else PartyRole.TO, one) }
        return storedMms(id = id, parties = parties, dateMs = date - date % 1_000, box = box)
    }

    private suspend fun row(
        message: StoredMessage,
        random: Random,
    ) {
        val kind = random.nextInt(8)
        if (kind < 3) return
        var row = world.rowFor(message)
        // Of an earlier message with this id, or of another chat at the same date.
        val date = message.dateMs - random.nextInt(2)
        if (kind == 3) row = world.rowFor(storedSms(id = message.ref.id, address = phoneSender(3), dateMs = date))
        if (kind == 3 && message.ref.kind == MessageKind.MMS) return
        world.derived.dao().insertRow(row)
    }

    private suspend fun note(
        message: StoredMessage,
        random: Random,
    ) {
        if (random.nextInt(4) > 0) return
        val exact = printsOf(message, OwnNumbers()).exact
        world.user.dao().insertNote(
            MessageDecisionRow(
                kind = message.ref.kind,
                providerId = message.ref.id,
                fingerprint = "made-up-${message.ref}",
                exactPrint = if (random.nextInt(3) == 0) "of-another" else exact,
                recipe = 1,
                dateMs = message.dateMs,
                country = listOf("GB", "IN", null)[random.nextInt(3)],
                changeSeq = 1,
            ),
        )
    }

    private fun Seen.all() =
        listOf(
            ref,
            exactPrint,
            fingerprint,
            dateMs,
            incoming,
            chatKey,
            senderKey,
            peerKey,
            country,
            codeProtected,
            wordRuleIds,
        ).toString()

    private suspend fun everyStub(): List<MessageStub> =
        (world.store.newestStubs(StorePosition(), 500) as StoreAnswer.Rows).value.stubs

    // As it was done before: every message without a row of its date is read whole.
    private suspend fun before(
        messages: SeenMessages,
        chatKey: String,
    ): List<String> {
        val rows = world.rows().associateBy { MessageRef(it.kind, it.providerId) }
        val candidates =
            everyStub().filter { stub ->
                val row = rows[stub.ref]
                row == null || row.dateMs != stub.dateMs || row.chatKey == chatKey
            }
        return all(messages, candidates.map { it.ref }).filter { it.chatKey == chatKey }.map { it.all() }.sorted()
    }

    private suspend fun all(
        messages: SeenMessages,
        refs: List<MessageRef>,
    ): List<Seen> {
        val stored = (world.store.read(refs) as StoreAnswer.Rows).value
        return checkNotNull(messages.shown(stored.map { MessageHandle(it.ref, printsOf(it, OwnNumbers()).exact) }))
    }

    @Test
    fun aChatHoldsTheMessagesItDidBeforeWithFewerRead() =
        runBlocking {
            repeat(WORLDS) { seed ->
                val random = Random(seed)
                world.startOver()
                world.phone.countries = mapOf(1 to "IN", 2 to "GB")
                world.ownNumbers = OwnNumbers(listOf(phoneSender(OWN)).filter { random.nextBoolean() })
                val made = (1L..30L).map { message(it, random) }
                made.forEach {
                    world.store.add(it)
                    row(it, random)
                    note(it, random)
                }
                val databases = OpenDatabases({ world.user }, { world.derived })
                val countries = Countries(FakePhoneState(), world.phone)
                val messages =
                    SeenMessages(databases, world.store, countries, world.phone, { world.ownNumbers }, world.phone)
                val keys = (all(messages, made.map { it.ref }).map { it.chatKey } + world.rows().map { it.chatKey })
                val failing = random.nextInt(5) == 0
                val without = made.filter { random.nextInt(8) == 0 }.map { it.ref }.toSet()
                keys.distinct().forEach { key ->
                    val expected = before(messages, key)
                    world.store.withoutParties = without
                    world.store.onCall = { if (failing && it == "readParties") world.store.failNext = 1 }

                    val found = checkNotNull(messages.chat(key)).map { it.all() }.sorted()

                    world.store.onCall = {}
                    assertEquals("world $seed, key ${keys.distinct().indexOf(key)}", expected, found)
                }
            }
        }
}
