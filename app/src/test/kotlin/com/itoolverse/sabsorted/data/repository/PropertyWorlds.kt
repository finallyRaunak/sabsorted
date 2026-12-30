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
import kotlin.random.Random

internal const val WORLDS = 100
internal const val WORLD_SENDERS = 5
internal const val WORLD_ALSO_INDEXED = 4
internal const val WORLD_MINUTE = 60_000L
internal const val WORLD_DAY = 86_400_000L

private val PHONE = FakePhone()

internal fun key(sender: Int) = "PHONE_NUMBER:${phoneSender(sender).replace(" ", "")}"

/**
 * Made-up worlds: rows missing, stale or of an old id, also of other senders or participants; SMS and
 * picture messages, some sent long after they are dated; random decisions and page sizes.
 */
internal class World(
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
    val blocked = (1..WORLD_SENDERS).filter { random.nextInt(8) == 0 }.toSet()

    /** Weeks after the messages: the rows of picture messages are then taken at their word for parties. */
    val isLongAfter = random.nextBoolean()

    fun close() {
        derived.close()
        user.close()
    }
}

internal fun repository(world: World) =
    StoredMessageRepository(
        databases = OpenDatabases({ world.user }, { world.derived }),
        store = world.store,
        sims = PHONE,
        formatter = PHONE,
        countries = Countries(FakePhoneState(), PHONE),
        ownNumbers = { OwnNumbers() },
        observed = emptyList(),
        importProgress = flowOf(ImportProgress.Finished),
        nowMs = { MADE_UP_TIME + if (world.isLongAfter) 30 * WORLD_DAY else 0 },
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
    val arrivedAt = if (isLate) dateMs - random.nextInt(2, 4) * WORLD_DAY else dateMs
    // Often at the very time of another message, which is where the order is tried.
    val sentAt =
        when {
            isLate -> dateMs - random.nextInt(3) * WORLD_MINUTE
            random.nextInt(8) == 0 -> dateMs + WORLD_DAY / 2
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
    val sender = random.nextInt(1, WORLD_SENDERS + 1)
    val isPicture = random.nextInt(5) == 0
    val others =
        if (isPicture && random.nextInt(3) == 0) listOf(sender % WORLD_SENDERS + 1) else emptyList()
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
    // Long after, a start of the app has written such a row of a picture message again.
    val isChecked = isLongAfter && made.ref.kind == MessageKind.MMS
    val former = if (stale == 4 && !isChecked) made.sender % WORLD_SENDERS + 1 else null
    val sender = former ?: if (isOfAnyChat) random.nextInt(1, WORLD_SENDERS + 1) else made.sender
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
        world.add(id, MADE_UP_TIME + (id - id % 2 * world.random.nextInt(2)) * WORLD_MINUTE)
    }
    return world
}

// Between two pages: a row is written or lost, and a message arrives or goes.
internal suspend fun World.change(): Set<MessageRef> {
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
        add(id, MADE_UP_TIME + (id + random.nextInt(-30, 2)) * WORLD_MINUTE, decide = false)
        touched += made.keys.single { it.id == id }
    }
    made.keys.filter { it !in touched }.randomOrNull(random)?.takeIf { random.nextBoolean() }?.let { ref ->
        store.remove(ref)
        touched += ref
    }
    return touched
}

// The rows as an import writes them: one for each message, of the message as it is.
internal suspend fun World.indexAll() {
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

internal fun eachWorld(check: suspend (World, Int) -> Unit) =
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
