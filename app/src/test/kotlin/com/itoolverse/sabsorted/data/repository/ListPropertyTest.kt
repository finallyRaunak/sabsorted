// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.itoolverse.sabsorted.data.derived.DerivedDatabase
import com.itoolverse.sabsorted.data.fake.FakeMessageStore
import com.itoolverse.sabsorted.data.fake.FakePhone
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.FakePhoneState
import com.itoolverse.sabsorted.data.user.DbInfoRow
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.data.user.SenderList
import com.itoolverse.sabsorted.data.user.SenderRuleRow
import com.itoolverse.sabsorted.data.user.UserDatabase
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

private const val WORLDS = 200
private const val SENDERS = 5
private const val MINUTE = 60_000L
private const val DAY = 86_400_000L

/** A message of a world, with all that was decided about it. */
@Suppress("LongParameterList") // One value for each thing decided.
private class Made(
    val message: StoredMessage,
    val sender: Int,
    val listDateMs: Long,
    val bin: Boolean,
    val archived: Boolean,
    val starred: Boolean,
    val marked: Boolean,
) {
    val id = message.ref.id
}

// Where each message is, worked out from the whole world and nothing else.
private fun placeOf(
    made: Made,
    blocked: Set<Int>,
) = when {
    made.bin -> MessagePlace.BIN
    made.sender in blocked && made.message.box == MessageBox.INBOX -> MessagePlace.BLOCKED
    made.marked -> MessagePlace.SPAM
    made.archived -> MessagePlace.ARCHIVE
    else -> MessagePlace.INBOX
}

private class Expected(
    all: Collection<Made>,
    private val blocked: Set<Int>,
) {
    private val sorted =
        all
            .filter { it.message.box != MessageBox.DRAFT }
            .sortedWith(compareByDescending<Made> { it.listDateMs }.thenByDescending { it.id })

    fun chats(place: MessagePlace): List<Int> {
        val showing = setOf(MessagePlace.INBOX, MessagePlace.ARCHIVE)
        val bySender = sorted.groupBy { it.sender }
        return bySender
            .mapNotNull { (sender, messages) ->
                val newest =
                    if (place in showing) {
                        messages
                            .firstOrNull { placeOf(it, blocked) in showing }
                            ?.takeIf { placeOf(it, blocked) == place }
                    } else {
                        messages.firstOrNull { placeOf(it, blocked) == place }
                    }
                newest?.let { sender to it }
            }.sortedBy { sorted.indexOf(it.second) }
            .map { it.first }
    }

    fun chat(sender: Int) =
        sorted
            .filter { it.sender == sender }
            .filter { placeOf(it, blocked) == MessagePlace.INBOX || placeOf(it, blocked) == MessagePlace.ARCHIVE }
            .map { it.id }

    fun starred() = sorted.filter { it.starred && !it.bin }.map { it.id }
}

/** 200 made-up worlds: rows missing, stale or of an old id, random decisions and page sizes. */
class ListPropertyTest {
    private val phone = FakePhone()

    private class World(
        val random: Random,
    ) {
        val store = FakeMessageStore()
        val derived =
            Room
                .inMemoryDatabaseBuilder<DerivedDatabase>()
                .setDriver(BundledSQLiteDriver())
                .build()
        val user =
            Room
                .inMemoryDatabaseBuilder<UserDatabase>()
                .setDriver(BundledSQLiteDriver())
                .build()
        val made = mutableMapOf<Long, Made>()
        val rows = mutableMapOf<Long, Long>()
        val blocked = (1..SENDERS).filter { random.nextInt(8) == 0 }.toSet()

        fun close() {
            derived.close()
            user.close()
        }
    }

    private val databasesOf = { world: World ->
        object : ListDatabases {
            override suspend fun <T> derived(work: suspend (DerivedDatabase) -> T): T? = work(world.derived)

            override suspend fun <T> user(work: suspend (UserDatabase) -> T): T? = work(world.user)
        }
    }

    private fun repository(world: World) =
        StoredMessageRepository(
            databases = databasesOf(world),
            store = world.store,
            sims = phone,
            formatter = phone,
            countries = Countries(FakePhoneState(), phone),
            ownNumbers = { OwnNumbers() },
            observed = emptyList(),
            importProgress = flowOf(ImportProgress.Finished),
            reading = ListReading(pageSize = world.random.nextInt(1, 9), pagesPerCall = world.random.nextInt(1, 4)),
        )

    private fun key(sender: Int) = "PHONE_NUMBER:${phoneSender(sender).replace(" ", "")}"

    private fun senderOf(chatKey: String) = (1..SENDERS).single { key(it) == chatKey }

    /**
     * Adds message [id]. One listed by its sending time gets a row, as without one it comes out of order, which
     * the tests of the chat pager cover.
     */
    private suspend fun World.add(
        id: Long,
        dateMs: Long,
        decide: Boolean = true,
    ) {
        val sender = random.nextInt(1, SENDERS + 1)
        val late = random.nextInt(12) == 0
        val box = if (random.nextInt(15) == 0) MessageBox.DRAFT else MessageBox.INBOX
        val message =
            storedSms(
                id = id,
                address = phoneSender(sender),
                body = "Made-up note $id of ${random.nextInt()}.",
                dateMs = dateMs,
                dateSentMs = if (late) dateMs + 3 * DAY else null,
                box = box,
            )
        store.add(message)

        fun one(outOf: Int) = decide && random.nextInt(outOf) == 0
        val entry =
            Made(message, sender, if (late) dateMs + 3 * DAY else dateMs, one(8), one(4), one(6), one(8))
        made[id] = entry
        val exact = printsOf(message, OwnNumbers()).exact
        if (listOf(entry.bin, entry.archived, entry.starred, entry.marked).any { it }) {
            user.dao().insertNote(noteOf(entry, id, exact))
        } else if (random.nextInt(6) == 0) {
            // Of another message that had this id: it must change nothing.
            user.dao().insertNote(noteOf(Made(message, sender, dateMs, true, true, true, true), id, "old-$id"))
        }
        if (late || random.nextInt(3) > 0) rows[id] = addRow(entry, exact)
    }

    private fun noteOf(
        made: Made,
        id: Long,
        exact: String,
    ) = MessageDecisionRow(
        kind = MessageKind.SMS,
        providerId = id,
        fingerprint = "made-up-$id",
        exactPrint = exact,
        recipe = 1,
        dateMs = made.message.dateMs,
        starredAt = 1L.takeIf { made.starred },
        archivedAt = 1L.takeIf { made.archived },
        binAt = 1L.takeIf { made.bin },
        markedSpamAt = 1L.takeIf { made.marked },
        changeSeq = 1,
    )

    // Sometimes of an earlier message with this id, and with any place at all: neither may count. One of
    // another date may be of any chat; one of the same date is only told apart by the print.
    private suspend fun World.addRow(
        made: Made,
        exact: String,
    ): Long {
        // A row listed late is looked up by its date, so a stale one of those keeps a date of its own.
        val stale = if (made.listDateMs == made.message.dateMs) random.nextInt(8) else 2 + random.nextInt(6)
        val row =
            messageRow(
                providerId = made.id,
                chatKey = key(if (stale == 0) random.nextInt(1, SENDERS + 1) else made.sender),
                senderKey = key(made.sender),
                listDateMs = made.listDateMs,
                dateMs = if (stale == 0) made.message.dateMs - 1 else made.message.dateMs,
                exactPrint = if (stale <= 1) "old-${made.id}" else exact,
                placement = MessagePlace.entries.random(random),
                category = Category.entries.random(random),
            )
        return derived.dao().insertRow(row)
    }

    private suspend fun world(seed: Int): World {
        val world = World(Random(seed))
        world.user.dao().putInfo(DbInfoRow(1, "made-up-generation", 1, null, null))
        world.blocked.forEach {
            world.user.dao().upsertSenderRule(SenderRuleRow(key(it), SenderList.BLOCKED, 1, null, 1))
        }
        val count = world.random.nextInt(0, 25)
        for (id in 1L..count) {
            // Two messages can have one time.
            world.add(id, MADE_UP_TIME + (id - id % 2 * world.random.nextInt(2)) * MINUTE)
        }
        return world
    }

    // Between two pages: a row is written or lost, and a message arrives or goes.
    private suspend fun World.change(): Set<Long> {
        val touched = mutableSetOf<Long>()
        made.keys.filter { it !in rows }.randomOrNull(random)?.let { id ->
            rows[id] = addRow(made.getValue(id), printsOf(made.getValue(id).message, OwnNumbers()).exact)
        }
        rows.keys
            .filter { made[it]?.let { one -> one.listDateMs == one.message.dateMs } == true }
            .randomOrNull(random)
            ?.let { id -> derived.dao().deleteRows(listOf(rows.remove(id)!!)) }
        if (random.nextBoolean()) {
            val id = (made.keys.maxOrNull() ?: 0) + 1
            add(id, MADE_UP_TIME + (id + random.nextInt(-30, 2)) * MINUTE, decide = false)
            touched += id
        }
        made.keys.filter { it !in touched }.randomOrNull(random)?.takeIf { random.nextBoolean() }?.let { id ->
            store.remove(MessageRef(MessageKind.SMS, id))
            touched += id
        }
        return touched
    }

    private fun eachWorld(check: suspend (World, Int) -> Unit) =
        runBlocking {
            repeat(WORLDS) { seed ->
                val world = world(seed)
                try {
                    check(world, seed)
                } finally {
                    world.close()
                }
            }
        }

    @Test
    fun everyListHoldsExactlyWhatTheStoreAndTheNotesSayOnceAndNewestFirst() =
        eachWorld { world, seed ->
            val expected = Expected(world.made.values, world.blocked)
            val lists = repository(world)
            val limit = world.random.nextInt(1, 7)
            for (place in MessagePlace.entries) {
                val chats = lists.chats(place).all(limit).map { senderOf(it.chatKey) }
                assertEquals("chats of $place, world $seed", expected.chats(place), chats)
            }
            val sender = world.random.nextInt(1, SENDERS + 1)
            val chat = lists.chat(key(sender)).all(limit).map { it.handle.ref.id }
            assertEquals("one chat, world $seed", expected.chat(sender), chat)
            val starred = lists.starred().all(limit).map { it.handle.ref.id }
            assertEquals("starred, world $seed", expected.starred(), starred)
        }

    // Each of [expected] is there once, and nothing is there twice.
    private fun <T> assertNoSkipNoRepeat(
        case: String,
        expected: List<T>,
        found: List<T>,
        allowed: Set<T>,
    ) {
        assertEquals("twice in $case", found.distinct(), found)
        assertTrue("left out of $case: ${expected - found.toSet()}", found.containsAll(expected))
        assertTrue("not of $case: ${found - allowed}", allowed.containsAll(found))
    }

    // One change after the first page of each list. What it did not touch is expected as it was.
    @Test
    fun aChangeBetweenPagesNeitherSkipsNorRepeatsWhatDidNotChange() =
        eachWorld { world, seed ->
            val before = world.made.values.toList()
            val sender = world.random.nextInt(1, SENDERS + 1)
            val lists = repository(world)
            val chat = lists.chat(key(sender))
            val chats = lists.chats(MessagePlace.INBOX)
            val starred = lists.starred()
            val limit = world.random.nextInt(1, 5)
            val firstOfChat = chat.next(limit)
            val firstChats = chats.next(limit)
            val firstStarred = starred.next(limit)

            val touched = world.change()

            val was = Expected(before, world.blocked)
            val disturbed = touched.map { id -> (before + world.made.values).first { it.id == id }.sender }.toSet()
            val wasChat = was.chat(sender)
            assertNoSkipNoRepeat(
                "one chat, world $seed",
                wasChat.filter { it !in touched },
                (firstOfChat + chat.all(limit)).map { it.handle.ref.id },
                (wasChat + Expected(world.made.values, world.blocked).chat(sender)).toSet(),
            )
            assertNoSkipNoRepeat(
                "chats, world $seed",
                was.chats(MessagePlace.INBOX) - disturbed,
                (firstChats + chats.all(limit)).map { senderOf(it.chatKey) },
                (before + world.made.values).map { it.sender }.toSet(),
            )
            assertNoSkipNoRepeat(
                "starred, world $seed",
                was.starred().filter { it !in touched },
                (firstStarred + starred.all(limit)).map { it.handle.ref.id },
                was.starred().toSet(),
            )
        }
}
