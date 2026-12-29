// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.Died
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.random.Random

private const val SEQUENCES = 75
private const val OPERATIONS = 8
private const val DEATH_WITHIN_STEPS = 40

/** 300 random sequences, in four classes so that each stays short. */
abstract class SyncSequences(
    private val firstSeed: Int,
) {
    @get:Rule
    val world = SyncWorld()

    private val stars = mutableSetOf<Long>()
    private var made = 0L

    @Test
    fun `after a clean pass rows match the store and notes are on their own message or waiting`() =
        runBlocking<Unit> {
            repeat(SEQUENCES) { sequence(firstSeed + it) }
        }

    private suspend fun sequence(seed: Int) {
        val random = Random(seed)
        if (seed > firstSeed) world.reset()
        stars.clear()
        made = 0
        repeat(random.nextInt(1, 5)) { add(random) }
        // Some sequences run beside an import that has read only its first page.
        var pages = 0
        val stopAfterFirst = random.nextInt(4) == 0
        FirstImport(world.store, world.derived, world.user, world.writer, world.phone, 2)
            .run { stopAfterFirst && pages++ == 1 }
        // What an import that stops here has passed: the ids it saw, and the date it came down to, of each kind.
        val passed = ImportPassed(world.everyMessage(), world.rows()).takeIf { stopAfterFirst }
        repeat(OPERATIONS) { operation(random, "seed $seed") }
        val isImportLeft = passed != null && random.nextBoolean()
        if (!isImportLeft) world.import.run()
        val end = world.pass.run()
        check(end == PassEnd.CLEAN) { "seed $seed ended $end" }
        world.assertInStep("seed $seed", stars, passed.takeIf { isImportLeft })
        world.assertNothingLeft("seed $seed")
    }

    private suspend fun operation(
        random: Random,
        case: String,
    ) {
        val some = world.everyMessage().randomOrNull(random)
        if (some != null && random.nextBoolean()) return changed(some, random)
        when (random.nextInt(4)) {
            0 -> add(random)
            1 -> world.keepsWhatItHas(case) { broken(random) }
            2 -> world.keepsWhatItHas(case) { dies(random) }
            else -> world.keepsWhatItHas(case) { world.pass.run() }
        }
    }

    // What another app, or the person, does to one message.
    private suspend fun changed(
        some: StoredMessage,
        random: Random,
    ) {
        val ref = some.ref
        when (random.nextInt(7)) {
            0 -> {
                world.store.remove(ref)
            }

            1 -> {
                world.store.replace(ref, made(ref, some.box, !some.isRead, some.dateMs, some))
            }

            // Another message under an id used before, or edited with a new date.
            2 -> {
                world.store.replace(ref, made(ref, MessageBox.INBOX, false, date()))
            }

            3 -> {
                note(some, random)
            }

            4 -> {
                editNoted(some)
            }

            5 -> {
                move(some)
            }

            else -> {
                world.store.replace(ref, made(ref, moved(some.box), some.isRead, some.dateMs, some))
            }
        }
    }

    // The same message under another id, as after a transfer.
    private suspend fun move(some: StoredMessage) {
        val highest = world.everyMessage().filter { it.ref.kind == some.ref.kind }.maxOf { it.ref.id }
        world.store.remove(some.ref)
        val ref = MessageRef(some.ref.kind, highest + 1)
        world.store.add(made(ref, some.box, some.isRead, some.dateMs, some))
    }

    private fun date() = MADE_UP_TIME + ++made * 1_000

    // Without [same] a message with words of its own.
    private fun made(
        ref: MessageRef,
        box: MessageBox,
        isRead: Boolean,
        dateMs: Long,
        same: StoredMessage? = null,
    ): StoredMessage {
        val text = same?.let(::textOf) ?: "Made-up line ${++made} about the garden."
        val address = same?.parties?.firstOrNull()?.address ?: phoneSender(1 + (made % 3).toInt())
        return if (ref.kind == MessageKind.SMS) {
            storedSms(id = ref.id, address = address, body = text, dateMs = dateMs, box = box, isRead = isRead)
        } else {
            storedMms(id = ref.id, parts = listOf(textPart(0, text)), dateMs = dateMs, box = box)
        }
    }

    private suspend fun add(random: Random) {
        val kind = if (random.nextInt(5) == 0) MessageKind.MMS else MessageKind.SMS
        val highest = world.everyMessage().filter { it.ref.kind == kind }.maxOfOrNull { it.ref.id } ?: 0
        // Now and then below the highest, where another app can put one.
        val free = (1..highest).firstOrNull { id -> world.everyMessage().none { it.ref == MessageRef(kind, id) } }
        val id = if (free != null && random.nextBoolean()) free else highest + 1
        world.store.add(made(MessageRef(kind, id), MessageBox.INBOX, false, date()))
    }

    private suspend fun note(
        message: StoredMessage,
        random: Random,
    ) {
        if (world.noteAt(message.ref) != null) return
        val star = ++made
        val isBinned = random.nextBoolean()
        val equal = world.everyMessage().count { world.exactOf(it) == world.exactOf(message) }
        world.addNote(message) {
            it.copy(
                starredAt = star,
                binAt = star.takeIf { isBinned },
                identicalCount = equal.takeIf { isBinned },
            )
        }
        stars += star
        world.catchUp.run()
    }

    // The same date and other words, which is looked for where there is a note.
    private suspend fun editNoted(message: StoredMessage) {
        if (world.noteAt(message.ref) == null) return
        world.store.replace(message.ref, made(message.ref, message.box, message.isRead, message.dateMs))
    }

    private fun moved(box: MessageBox) =
        when (box) {
            MessageBox.INBOX -> MessageBox.SENT
            MessageBox.SENT -> MessageBox.FAILED
            else -> MessageBox.INBOX
        }

    private suspend fun broken(random: Random) {
        val at = random.nextInt(1, 6)
        val losesRole = random.nextBoolean()
        var calls = 0
        world.store.onCall = {
            val isNow = ++calls == at
            if (isNow && losesRole) world.store.ready = false
            if (isNow && !losesRole) world.store.failNext = 1
        }
        world.pass.run()
        world.store.onCall = {}
        world.store.ready = true
        world.store.failNext = 0
    }

    private suspend fun dies(random: Random) {
        if (random.nextBoolean()) {
            val at = random.nextInt(1, 6)
            var calls = 0
            world.store.onCall = { if (++calls >= at) throw Died() }
        } else {
            world.driver.dieAt = world.driver.steps + random.nextInt(1, DEATH_WITHIN_STEPS)
        }
        world.pass.run()
        world.store.onCall = {}
        world.restart()
    }
}

class SyncSequencesATest : SyncSequences(0)

class SyncSequencesBTest : SyncSequences(SEQUENCES)

class SyncSequencesCTest : SyncSequences(SEQUENCES * 2)

class SyncSequencesDTest : SyncSequences(SEQUENCES * 3)
