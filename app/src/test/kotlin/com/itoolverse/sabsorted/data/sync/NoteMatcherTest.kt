// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.StoredMessage
import com.itoolverse.sabsorted.data.user.MessageDecisionRow
import com.itoolverse.sabsorted.parser.Category
import com.itoolverse.sabsorted.parser.fixtures.foreignSender
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val AT = 1_767_225_600_123L

class NoteMatcherTest {
    @get:Rule
    val world = SyncWorld()

    private fun sms(
        id: Long,
        address: String = phoneSender(1),
        dateMs: Long = AT,
        body: String = "Made-up test message.",
    ) = storedSms(id = id, address = address, dateMs = dateMs, body = body)

    private suspend fun write(vararg messages: StoredMessage): WriteResult {
        messages.forEach(world.store::add)
        return world.writer.write(messages.toList(), Origin.IMPORT)
    }

    @Test
    fun `a note follows its message to a new id`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(3)) { it.copy(starredAt = 5) }

            write(sms(8))

            assertEquals(8L, world.noteById(id).providerId)
            assertNull(world.noteById(id).unmatchedSince)
        }

    @Test
    fun `another message at the old id is not given the note`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(3)) { it.copy(binAt = 5, identicalCount = 1) }

            write(sms(3, body = "Another made-up line."))

            assertNull(world.noteById(id).providerId)
            assertNotNull(world.noteById(id).unmatchedSince)
            assertEquals(MessagePlace.INBOX, world.rows().single().placement)
        }

    @Test
    fun `two notes whose messages changed places each follow their own`() =
        runBlocking<Unit> {
            val first = world.addNote(sms(1, body = "First.")) { it.copy(starredAt = 1) }
            val second = world.addNote(sms(2, body = "Second.")) { it.copy(starredAt = 2) }

            write(sms(1, body = "Second."), sms(2, body = "First."))

            assertEquals(2L, world.noteById(first).providerId)
            assertEquals(1L, world.noteById(second).providerId)
        }

    @Test
    fun `one note goes to one of two equal messages, the lowest free id`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(9), providerId = null) { it.copy(starredAt = 1) }

            write(sms(4), sms(5))

            assertEquals(4L, world.noteById(id).providerId)
            assertNull(world.noteAt(sms(5).ref))
        }

    @Test
    fun `two notes of equal messages take one each`() =
        runBlocking<Unit> {
            val first = world.addNote(sms(9), providerId = null) { it.copy(starredAt = 1) }
            val second = world.addNote(sms(8), providerId = null) { it.copy(starredAt = 2) }

            write(sms(4), sms(5))

            assertEquals(setOf(4L, 5L), setOf(world.noteById(first).providerId, world.noteById(second).providerId))
        }

    @Test
    fun `a waiting note that only records a country and one with an act can wait for the same message`() =
        runBlocking<Unit> {
            world.addNote(sms(9), providerId = null) { it.copy(country = "IN", decidedAt = null) }
            val starred = world.addNote(sms(8), providerId = null) { it.copy(starredAt = 1, decidedSeq = 7) }

            assertEquals(WriteResult.WRITTEN, write(sms(4)))

            assertEquals(4L, world.noteById(starred).providerId)
        }

    @Test
    fun `of two waiting notes the one acted on last takes the message, also when it was made first`() =
        runBlocking<Unit> {
            val later = world.addNote(sms(9), providerId = null) { it.copy(starredAt = 1, decidedSeq = 8) }
            val earlier =
                world.addNote(sms(8), providerId = null) { it.copy(binAt = 5, identicalCount = 1, decidedSeq = 7) }

            write(sms(4))

            assertEquals(4L, world.noteById(later).providerId)
            assertNull(world.noteById(earlier).providerId)
            assertEquals(MessagePlace.INBOX, world.rows().single().placement)
        }

    @Test
    fun `a newer note with nothing to carry still takes its turn, so a star taken off does not come back`() =
        runBlocking<Unit> {
            world.addNote(sms(3), providerId = null) { it.copy(starredAt = 1, decidedSeq = 1) }
            world.addNote(sms(3), providerId = null) { it.copy(decidedSeq = 2) }
            val rounded = sms(7, dateMs = AT - AT % 1_000)

            write(rounded)

            assertNull(world.noteAt(rounded.ref)?.starredAt)
        }

    @Test
    fun `a newer note that only hides and only fits compatibly claims nothing`() =
        runBlocking<Unit> {
            val rounded = sms(8, dateMs = AT - AT % 1_000)
            val hiding =
                listOf<(MessageDecisionRow) -> MessageDecisionRow>(
                    { it.copy(binAt = 5, identicalCount = 1) },
                    { it.copy(archivedAt = 5) },
                    { it.copy(markedSpamAt = 5) },
                )
            hiding.forEach { hide ->
                world.reset()
                val starred = world.addNote(sms(9), providerId = null) { it.copy(starredAt = 1, decidedSeq = 1) }
                world.addNote(rounded, providerId = null) { hide(it).copy(decidedSeq = 2) }

                write(sms(4))

                assertEquals(4L, world.noteById(starred).providerId)
            }
        }

    @Test
    fun `of the two notes a compatible match leaves, the one that carries takes the next turn`() =
        runBlocking<Unit> {
            world.addNote(sms(3), providerId = null) { it.copy(binAt = 5, identicalCount = 1, decidedSeq = 2) }
            world.addNote(sms(3), providerId = null) { it.copy(starredAt = 1, decidedSeq = 2) }
            val rounded = sms(7, dateMs = AT - AT % 1_000)

            write(rounded)

            assertEquals(1L, world.noteAt(rounded.ref)?.starredAt)
        }

    @Test
    fun `a newer note that fits compatibly comes before an older bin entry that fits exactly`() =
        runBlocking<Unit> {
            val binned =
                world.addNote(sms(9), providerId = null) { it.copy(binAt = 5, identicalCount = 1, decidedSeq = 1) }
            val rounded = sms(8, dateMs = AT - AT % 1_000)
            world.addNote(rounded, providerId = null) { it.copy(keptAt = 6, decidedSeq = 2) }

            write(sms(4))

            assertNull(world.noteById(binned).providerId)
            assertEquals(6L, world.noteAt(sms(4).ref)?.keptAt)
            assertEquals(MessagePlace.INBOX, world.rows().single().placement)
        }

    @Test
    fun `a bin entry stays unmatched when one of the equal messages it counted is missing`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(9), providerId = null) { it.copy(binAt = 5, identicalCount = 2) }

            write(sms(4))

            assertNull(world.noteById(id).providerId)
            assertEquals(MessagePlace.INBOX, world.rows().single().placement)
        }

    @Test
    fun `a bin entry matched again hides one message and counts its days from now`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(9), providerId = null) { it.copy(binAt = 5, identicalCount = 2) }

            write(sms(4), sms(5))

            assertEquals(4L, world.noteById(id).providerId)
            assertEquals(world.phone.now, world.noteById(id).binAt)
            assertEquals(listOf(MessagePlace.BIN, MessagePlace.INBOX), world.rows().map { it.placement })
        }

    @Test
    fun `a bin entry counts again when another equal message is added`() =
        runBlocking<Unit> {
            write(sms(4))
            val id = world.addNote(sms(4)) { it.copy(binAt = 5, identicalCount = 1) }

            write(sms(5))

            assertEquals(2, world.noteById(id).identicalCount)
            assertEquals(4L, world.noteById(id).providerId)
        }

    @Test
    fun `a bin entry matched to one of two equal messages counts both, and never moves to the other`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(9), providerId = null) { it.copy(binAt = 5, identicalCount = 1) }
            write(sms(4), sms(5))
            assertEquals(4L, world.noteById(id).providerId)
            assertEquals(2, world.noteById(id).identicalCount)

            world.store.remove(sms(4).ref)
            world.pass.run()

            assertNull(world.noteById(id).providerId)
            assertEquals(MessagePlace.INBOX, world.rowOf(sms(5).ref).placement)
        }

    @Test
    fun `a waiting bin entry counts equal messages that other notes hold`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(9), providerId = null) { it.copy(binAt = 5, identicalCount = 1) }
            world.addNote(sms(4)) { it.copy(starredAt = 1) }
            world.addNote(sms(5)) { it.copy(starredAt = 2) }

            write(sms(4), sms(5))

            assertNull(world.noteById(id).providerId)
            assertEquals(2, world.noteById(id).identicalCount)
        }

    @Test
    fun `a bin entry that was never counted takes no count from messages it is not linked to`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(3)) { it.copy(binAt = 5, identicalCount = null) }

            // The id holds another message, and two equal ones are on the same page.
            write(sms(3, body = "Another made-up line."), sms(4), sms(5))
            world.writer.write(listOf(sms(4), sms(5)), Origin.REBUILD)

            assertNull(world.noteById(id).providerId)
            assertNull(world.noteById(id).identicalCount)
            assertTrue(world.rows().none { it.placement == MessagePlace.BIN })
        }

    private suspend fun twoInOneSecond(
        first: Long,
        second: Long,
    ) {
        val start = AT - AT % 1_000
        val id = world.addNote(sms(3, dateMs = start), providerId = null) { it.copy(starredAt = 1) }
        // The other is on a later page.
        world.store.add(sms(second, dateMs = start + 200))

        write(sms(first, dateMs = start + 100))

        assertEquals(1L, world.noteById(id).starredAt)
        assertTrue(world.allNotes().none { it.id != id })
    }

    @Test
    fun `two messages within the note's whole second get nothing, also when one is on no page`() =
        runBlocking<Unit> { twoInOneSecond(first = 7, second = 20) }

    @Test
    fun `two messages within the note's whole second get nothing, with the ids the other way round`() =
        runBlocking<Unit> { twoInOneSecond(first = 20, second = 7) }

    @Test
    fun `the only message within the note's whole second takes what may follow`() =
        runBlocking<Unit> {
            val start = AT - AT % 1_000
            world.addNote(sms(3, dateMs = start), providerId = null) { it.copy(starredAt = 1) }
            world.store.add(sms(8, dateMs = start + 1_000))
            val message = sms(7, dateMs = start + 999)

            write(message)

            assertEquals(1L, world.noteAt(message.ref)?.starredAt)
        }

    @Test
    fun `over a number that lost its country code only what may follow follows`() =
        runBlocking<Unit> {
            val id =
                world.addNote(sms(3), providerId = null) {
                    val acted = it.copy(decidedSeq = 6, markedSpamAt = 3)
                    acted.copy(starredAt = 1, correctedCategory = Category.MONEY, binAt = 2)
                }
            val without = sms(7, address = phoneSender(1).removePrefix("+91"))

            write(without)

            val new = checkNotNull(world.noteAt(without.ref))
            assertEquals(1L, new.starredAt)
            // What followed keeps its place among the person's acts.
            assertEquals(6L, new.decidedSeq)
            assertEquals(Category.MONEY, new.correctedCategory)
            assertNull(new.binAt)
            assertNull(new.markedSpamAt)
            val old = world.noteById(id)
            assertNull(old.providerId)
            assertNull(old.starredAt)
            assertEquals(2L, old.binAt)
            assertEquals(3L, old.markedSpamAt)
        }

    @Test
    fun `a time without milliseconds is compatible`() =
        runBlocking<Unit> {
            world.addNote(sms(3), providerId = null) { it.copy(starredAt = 1) }
            val rounded = sms(7, dateMs = AT - AT % 1_000)

            write(rounded)

            assertEquals(1L, world.noteAt(rounded.ref)?.starredAt)
        }

    @Test
    fun `two compatible messages get nothing`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(3), providerId = null) { it.copy(starredAt = 1) }
            val without = phoneSender(1).removePrefix("+91")

            write(sms(7, address = without), sms(8, address = without))

            assertEquals(1L, world.noteById(id).starredAt)
            assertTrue(world.allNotes().none { it.id != id })
        }

    @Test
    fun `two country codes or two different milliseconds are another message`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(3, address = foreignSender(1)), providerId = null) { it.copy(starredAt = 1) }
            val other = "+91" + foreignSender(1).removePrefix("+44")

            write(sms(7, address = other), sms(8, address = foreignSender(1), dateMs = AT + 1))

            assertEquals(1L, world.noteById(id).starredAt)
            assertNull(world.noteById(id).providerId)
        }

    @Test
    fun `without an answer of the store the note stays and the page is not written`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(9), providerId = null) { it.copy(binAt = 5, identicalCount = 1) }
            world.store.onCall = { if (it == "readAt") world.store.failNext = 1 }

            assertEquals(WriteResult.FAILED, write(sms(4)))

            assertNull(world.noteById(id).providerId)
            assertTrue(world.rows().isEmpty())
        }

    @Test
    fun `a note linked to an id that holds nothing is pointed at its message`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(3)) { it.copy(starredAt = 5) }

            write(sms(8, body = "Made-up test message."))

            assertEquals(8L, world.noteById(id).providerId)
        }

    @Test
    fun `a note that only records a country does not move between two equal messages`() =
        runBlocking<Unit> {
            val number = phoneSender(1).removePrefix("+91")
            world.phone.countries = mapOf(1 to "IN")
            val first = storedSms(id = 4, address = number, subId = 1, dateMs = AT)
            val second = storedSms(id = 5, address = number, subId = 1, dateMs = AT)
            write(first, second)
            val spare = world.addNote(first, providerId = null) { it.copy(country = "IN", decidedAt = null) }
            val notes = world.allNotes().map { it.id to it.providerId }
            val changes =
                world.user
                    .dao()
                    .info()
                    ?.lastChange

            repeat(3) { world.writer.write(listOf(first, second), Origin.REBUILD) }

            assertEquals(notes, world.allNotes().map { it.id to it.providerId })
            assertEquals(
                changes,
                world.user
                    .dao()
                    .info()
                    ?.lastChange,
            )
            assertNull(world.noteById(spare).providerId)
        }

    @Test
    fun `a copy in the same whole second on no page makes a compatible match unsure`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(3), providerId = null) { it.copy(starredAt = 1) }
            val without = phoneSender(1).removePrefix("+91")
            val second = AT - AT % 1_000
            world.store.add(sms(20, address = without, dateMs = second))

            write(sms(7, address = without))

            assertEquals(1L, world.noteById(id).starredAt)
        }

    @Test
    fun `a note made by another recipe is left as it is`() =
        runBlocking<Unit> {
            val id = world.addNote(sms(3)) { it.copy(recipe = 0, exactPrint = "older", starredAt = 1) }

            write(sms(3))

            assertEquals(3L, world.noteById(id).providerId)
        }

    @Test
    fun `a note that only records a country makes way for a decision`() =
        runBlocking<Unit> {
            val number = phoneSender(1).removePrefix("+91")
            world.phone.countries = mapOf(1 to "IN")
            val message = storedSms(id = 4, address = number, subId = 1, dateMs = AT)
            write(message)
            val id = world.addNote(message, providerId = null) { it.copy(starredAt = 1) }

            world.writer.write(listOf(message), Origin.REBUILD)

            assertEquals(4L, world.noteById(id).providerId)
            assertEquals("IN", world.noteById(id).country)
        }
}
