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
import com.itoolverse.sabsorted.data.fake.OpenDatabases
import com.itoolverse.sabsorted.data.fake.messageRow
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.identity.listDateOf
import com.itoolverse.sabsorted.data.identity.printsOf
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.model.partyMarkOf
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

private const val WORLDS = 100
private const val SENDERS = 5
private const val ALSO_INDEXED = 4
private const val MINUTE = 60_000L
private const val DAY = 86_400_000L

private val PLACES_SHOWING = setOf(MessagePlace.INBOX, MessagePlace.ARCHIVE)

private fun key(sender: Int) = "PHONE_NUMBER:${phoneSender(sender).replace(" ", "")}"

/** A message of a world, with all that was decided about it. */
@Suppress("LongParameterList") // One value for each thing decided.
private class Made(
    val message: StoredMessage,
    val sender: Int,
    /** The other participants, of a picture message. */
    val others: List<Int>,
    val listDateMs: Long,
    val bin: Boolean,
    val archived: Boolean,
    val starred: Boolean,
    val marked: Boolean,
) {
    val ref = message.ref

    val chatKey = (others + sender).map(::key).sorted().joinToString("\n")

    /** The category of its row, when it has a row that counts. */
    var category: Category? = null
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
            .sortedWith(
                compareByDescending<Made> { it.listDateMs }
                    .thenByDescending { it.ref.id }
                    .thenBy { it.ref.kind },
            )

    val chatKeys = sorted.map { it.chatKey }.distinct()

    /** The newest message of each chat of [place], of [category] when given, newest first. */
    fun chats(
        place: MessagePlace,
        category: Category? = null,
    ): List<Pair<String, MessageRef>> =
        sorted
            .groupBy { it.chatKey }
            .mapNotNull { (chatKey, messages) ->
                val isShowing = place in PLACES_SHOWING
                val side =
                    messages
                        .firstOrNull { placeOf(it, blocked) in PLACES_SHOWING }
                        ?.let { placeOf(it, blocked) }
                val newest =
                    messages
                        .filter {
                            if (isShowing) {
                                placeOf(it, blocked) in PLACES_SHOWING
                            } else {
                                placeOf(it, blocked) == place
                            }
                        }.firstOrNull { category == null || it.category == category }
                        ?.takeIf { !isShowing || side == place }
                newest?.let { chatKey to it }
            }.sortedBy { sorted.indexOf(it.second) }
            .map { it.first to it.second.ref }

    fun chat(chatKey: String) =
        sorted
            .filter { it.chatKey == chatKey && placeOf(it, blocked) in PLACES_SHOWING }
            .map { it.ref }

    fun starred() = sorted.filter { it.starred && !it.bin }.map { it.ref }
}

/**
 * Made-up worlds: rows missing, stale or of an old id, also of other senders or participants; SMS and
 * picture messages, some sent long after they are dated; random decisions and page sizes.
 */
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
        val made = mutableMapOf<MessageRef, Made>()
        val rows = mutableMapOf<MessageRef, Long>()
        val blocked = (1..SENDERS).filter { random.nextInt(8) == 0 }.toSet()

        fun close() {
            derived.close()
            user.close()
        }
    }

    private fun repository(world: World) =
        StoredMessageRepository(
            databases = OpenDatabases({ world.user }, { world.derived }),
            store = world.store,
            sims = phone,
            formatter = phone,
            countries = Countries(FakePhoneState(), phone),
            ownNumbers = { OwnNumbers() },
            observed = emptyList(),
            importProgress = flowOf(ImportProgress.Finished),
            reading =
                ListReading(
                    pageSize = world.random.nextInt(1, 9),
                    pagesPerCall = world.random.nextInt(1, 4),
                    listPageSize = world.random.nextInt(1, 9),
                ),
        )

    @Suppress("LongParameterList") // One for each thing a message is made of.
    private fun madeUpMessage(
        random: Random,
        id: Long,
        dateMs: Long,
        sender: Int,
        others: List<Int>,
        isPicture: Boolean,
    ): StoredMessage {
        // Sent long after the date, as of a message that arrived while the clock was days behind; or within a day.
        val isLate = random.nextInt(6) == 0
        val arrivedAt = if (isLate) dateMs - random.nextInt(2, 4) * DAY else dateMs
        val sentAt =
            when {
                isLate -> dateMs + MINUTE / 2
                random.nextInt(8) == 0 -> dateMs + DAY / 2
                else -> null
            }
        val box = if (random.nextInt(15) == 0) MessageBox.DRAFT else MessageBox.INBOX
        // As Android gives one for each set of parties; now and then it is not known.
        val thread = (others.fold(sender) { all, one -> all * 10 + one }).toLong().takeIf { random.nextInt(8) > 0 }
        val parties =
            listOf(Party(PartyRole.FROM, phoneSender(sender))) +
                others.map { Party(PartyRole.TO, phoneSender(it)) }
        val text = "Made-up note $id of ${random.nextInt()}."
        return StoredMessage(
            MessageRef(if (isPicture) MessageKind.MMS else MessageKind.SMS, id),
            box,
            parties,
            if (isPicture) "" else text,
            arrivedAt,
            sentAt,
            false,
            null,
            thread,
            parts = if (isPicture) listOf(textPart(0, text)) else emptyList(),
        )
    }

    private suspend fun World.add(
        id: Long,
        dateMs: Long,
        decide: Boolean = true,
    ) {
        val sender = random.nextInt(1, SENDERS + 1)
        val isPicture = random.nextInt(5) == 0
        val others =
            if (isPicture && random.nextInt(3) == 0) listOf(sender % SENDERS + 1) else emptyList()
        val message = madeUpMessage(random, id, dateMs, sender, others, isPicture)
        store.add(message)

        fun one(outOf: Int) = decide && random.nextInt(outOf) == 0
        val listDateMs = listDateOf(message.dateMs, message.dateSentMs)
        val entry = Made(message, sender, others, listDateMs, one(8), one(4), one(6), one(8))
        made[message.ref] = entry
        val exact = printsOf(message, OwnNumbers()).exact
        if (listOf(entry.bin, entry.archived, entry.starred, entry.marked).any { it }) {
            user.dao().insertNote(noteOf(entry, exact))
        } else if (random.nextInt(6) == 0) {
            // Of another message that had this id: it must change nothing.
            val another = Made(message, sender, others, listDateMs, true, true, true, true)
            user.dao().insertNote(noteOf(another, "old-$id"))
        }
        if (random.nextInt(3) > 0) rows[message.ref] = addRow(entry, exact)
    }

    private fun noteOf(
        made: Made,
        exact: String,
    ) = MessageDecisionRow(
        kind = made.ref.kind,
        providerId = made.ref.id,
        fingerprint = "made-up-${made.ref}",
        exactPrint = exact,
        recipe = 1,
        dateMs = made.message.dateMs,
        starredAt = 1L.takeIf { made.starred },
        archivedAt = 1L.takeIf { made.archived },
        binAt = 1L.takeIf { made.bin },
        markedSpamAt = 1L.takeIf { made.marked },
        changeSeq = 1,
    )

    // Sometimes of an earlier message with this id, with any place at all: neither may count. One of another
    // date or box, or without a known thread, may be of any chat. One of other parties is of their chat, with
    // all else as the message has it. Where all of that agrees, only the print is another.
    @Suppress("CyclomaticComplexMethod") // One choice for each way a row can be stale.
    private suspend fun World.addRow(
        made: Made,
        exact: String,
    ): Long {
        val stale = random.nextInt(10)
        val message = made.message
        val thread = message.threadId
        val isOfAnyChat = stale == 0 || stale == 1 || stale == 2 || (stale == 3 && thread == null)
        val former = if (stale == 4) made.sender % SENDERS + 1 else null
        val sender = former ?: if (isOfAnyChat) random.nextInt(1, SENDERS + 1) else made.sender
        val parties = if (former == null) message.parties else listOf(Party(PartyRole.FROM, phoneSender(former)))
        val category = Category.entries.random(random)
        val row =
            messageRow(
                providerId = made.ref.id,
                kind = made.ref.kind,
                chatKey = if (former != null || isOfAnyChat) key(sender) else made.chatKey,
                partyMark = partyMarkOf(parties),
                senderKey = key(sender),
                listDateMs = made.listDateMs,
                dateMs = if (stale == 0) message.dateMs - 1 else message.dateMs,
                box = if (stale == 1) MessageBox.OUTBOX else message.box,
                threadId = if (stale == 2 && thread != null) thread + 1_000 else thread,
                exactPrint = if (stale <= 4) "old-${made.ref.id}" else exact,
                placement = MessagePlace.entries.random(random),
                ruleCategory = category,
            )
        made.category = category.takeIf { stale > 4 }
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
    private suspend fun World.change(): Set<MessageRef> {
        val touched = mutableSetOf<MessageRef>()
        made.keys.filter { it !in rows }.randomOrNull(random)?.let { ref ->
            rows[ref] = addRow(made.getValue(ref), printsOf(made.getValue(ref).message, OwnNumbers()).exact)
        }
        rows.keys.randomOrNull(random)?.let { ref ->
            derived.dao().deleteRows(listOf(rows.remove(ref)!!))
            made.getValue(ref).category = null
        }
        if (random.nextBoolean()) {
            val id = (made.keys.maxOfOrNull { it.id } ?: 0) + 1
            add(id, MADE_UP_TIME + (id + random.nextInt(-30, 2)) * MINUTE, decide = false)
            touched += made.keys.single { it.id == id }
        }
        made.keys.filter { it !in touched }.randomOrNull(random)?.takeIf { random.nextBoolean() }?.let { ref ->
            store.remove(ref)
            touched += ref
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

    private suspend fun assertLists(
        world: World,
        case: String,
    ) {
        val expected = Expected(world.made.values, world.blocked)
        val lists = repository(world)
        val limit = world.random.nextInt(1, 7)
        // Every place as All, and one of them as a tab.
        val tab = MessagePlace.entries.random(world.random)
        val shown = mutableMapOf<MessagePlace, List<String>>()
        for (place in MessagePlace.entries) {
            val tabs = if (place == tab) listOf(Category.entries.random(world.random)) else emptyList()
            for (category in listOf(null) + tabs) {
                val chats = lists.chats(place, category).all(limit).map { it.chatKey to it.newest.handle.ref }
                assertEquals("$category chats of $place, $case", expected.chats(place, category), chats)
                if (category == null) shown[place] = chats.map { it.first }
            }
        }
        val inBoth = shown.getValue(MessagePlace.INBOX).intersect(shown.getValue(MessagePlace.ARCHIVE).toSet())
        assertEquals("in the inbox and in Archive, $case", emptySet<String>(), inBoth)
        // Each chat opens to its messages, so every chat that a list shows opens to the one it shows.
        for (chatKey in expected.chatKeys) {
            val chat = lists.chat(chatKey).all(limit).map { it.handle.ref }
            assertEquals("chat ${expected.chatKeys.indexOf(chatKey)}, $case", expected.chat(chatKey), chat)
        }
        val starred = lists.starred().all(limit).map { it.handle.ref }
        assertEquals("starred, $case", expected.starred(), starred)
    }

    // The rows as an import writes them: one for each message, of the message as it is.
    private suspend fun World.indexAll() {
        derived.dao().deleteRows(rows.values.toList())
        made.values.forEach {
            val category = Category.entries.random(random)
            rows[it.ref] =
                derived.dao().insertRow(
                    messageRow(
                        providerId = it.ref.id,
                        kind = it.ref.kind,
                        chatKey = it.chatKey,
                        senderKey = key(it.sender),
                        partyMark = partyMarkOf(it.message.parties),
                        listDateMs = it.listDateMs,
                        dateMs = it.message.dateMs,
                        box = it.message.box,
                        threadId = it.message.threadId,
                        exactPrint = printsOf(it.message, OwnNumbers()).exact,
                        placement = placeOf(it, blocked),
                        ruleCategory = category,
                    ),
                )
            it.category = category
        }
    }

    @Test
    fun everyListHoldsExactlyWhatTheStoreAndTheNotesSayOnceAndNewestFirst() =
        eachWorld { world, seed ->
            assertLists(world, "world $seed")
            // And as after an import, in some of them.
            if (seed % ALSO_INDEXED == 0) {
                world.indexAll()
                assertLists(world, "world $seed with every row")
            }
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
            val chatKey = key(world.random.nextInt(1, SENDERS + 1))
            val lists = repository(world)
            val chat = lists.chat(chatKey)
            val chats = MessagePlace.entries.associateWith { lists.chats(it) }
            val starred = lists.starred()
            val limit = world.random.nextInt(1, 5)
            val firstOfChat = chat.next(limit)
            val firstChats = chats.mapValues { it.value.next(limit) }
            val firstStarred = starred.next(limit)

            val touched = world.change()

            val was = Expected(before, world.blocked)
            val all = before + world.made.values
            val disturbed = touched.map { ref -> all.first { it.ref == ref }.chatKey }.toSet()
            val wasChat = was.chat(chatKey)
            assertNoSkipNoRepeat(
                "one chat, world $seed",
                wasChat.filter { it !in touched },
                (firstOfChat + chat.all(limit)).map { it.handle.ref },
                (wasChat + Expected(world.made.values, world.blocked).chat(chatKey)).toSet(),
            )
            chats.forEach { (place, pager) ->
                assertNoSkipNoRepeat(
                    "chats of $place, world $seed",
                    was.chats(place).map { it.first } - disturbed,
                    (firstChats.getValue(place) + pager.all(limit)).map { it.chatKey },
                    all.map { it.chatKey }.toSet(),
                )
            }
            assertNoSkipNoRepeat(
                "starred, world $seed",
                was.starred().filter { it !in touched },
                (firstStarred + starred.all(limit)).map { it.handle.ref },
                was.starred().toSet(),
            )
        }
}
