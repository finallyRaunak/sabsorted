// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import androidx.room3.useWriterConnection
import com.itoolverse.sabsorted.data.derived.HitFilter
import com.itoolverse.sabsorted.data.derived.SyncKey
import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.fake.textPart
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessagePlace
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.model.Party
import com.itoolverse.sabsorted.data.model.PartyRole
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

private const val DAY = 86_400_000L

private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

private fun sms(
    id: Long,
    body: String = "Made-up line number $id about the garden.",
    dateMs: Long = MADE_UP_TIME + id * 1_000,
    box: MessageBox = MessageBox.INBOX,
    isRead: Boolean = false,
) = storedSms(id = id, body = body, dateMs = dateMs, box = box, isRead = isRead)

class LightPassTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun imported(vararg ids: Long) {
        ids.forEach { world.store.add(sms(it)) }
        world.import.run()
    }

    private suspend fun ids() = world.rows().map { it.providerId }.sorted()

    private suspend fun found(word: String) =
        world.derived
            .search()
            .hits(HitFilter(word), 10)
            .size

    @Test
    fun `a message another app added is written`() =
        runBlocking<Unit> {
            imported(2, 3)
            world.store.add(sms(1))
            world.store.add(sms(9))
            world.store.add(storedMms(id = 4))

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(listOf(1L, 2L, 3L, 4L, 9L), ids())
        }

    @Test
    fun `a removed message loses its row, values and words and its note waits`() =
        runBlocking<Unit> {
            imported(1, 2)
            val note = world.addNote(sms(2)) { it.copy(starredAt = 5) }
            world.store.remove(ref(2))

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(listOf(1L), ids())
            assertNull(world.noteById(note).providerId)
            assertEquals(5L, world.noteById(note).starredAt)
            assertNotNull(world.noteById(note).unmatchedSince)
            assertEquals(1, found("garden"))
            assertNotNull(world.derived.dao().state(SyncKey.INDEX_CLEANUP_DUE))
        }

    @Test
    fun `a note at an id with neither row nor message is unlinked`() =
        runBlocking<Unit> {
            imported(1)
            val note = world.addNote(sms(7)) { it.copy(starredAt = 5) }

            world.pass.run()

            assertNull(world.noteById(note).providerId)
        }

    @Test
    fun `a failed or refused answer removes nothing and unlinks nothing`() =
        runBlocking<Unit> {
            imported(1, 2)
            val note = world.addNote(sms(2)) { it.copy(starredAt = 5) }
            world.store.remove(ref(2))
            for (method in listOf("stubs", "stubsAt")) {
                for (lost in listOf(false, true)) {
                    world.store.onCall = {
                        if (it == method && lost) world.store.ready = false
                        if (it == method && !lost) world.store.failNext = 1
                    }

                    val expected = if (lost) PassEnd.NO_ACCESS else PassEnd.FAILED
                    assertEquals("$method $lost", expected, world.pass.run())
                    assertEquals("$method $lost", listOf(1L, 2L), ids())
                    assertEquals("$method $lost", 2L, world.noteById(note).providerId)
                    world.store.onCall = {}
                    world.store.ready = true
                    world.store.failNext = 0
                }
            }
        }

    @Test
    fun `a role lost between the walk and the second question removes nothing`() =
        runBlocking<Unit> {
            imported(1, 2)
            world.store.remove(ref(2))
            var reads = 0
            world.store.onCall = { if (it == "stubsAt" && ++reads == 1) world.store.ready = false }

            assertEquals(PassEnd.NO_ACCESS, world.pass.run())

            assertEquals(listOf(1L, 2L), ids())
        }

    @Test
    fun `an id used again for a later message is written anew and the old note waits`() =
        runBlocking<Unit> {
            imported(1, 2)
            val note = world.addNote(sms(2)) { it.copy(binAt = 5, identicalCount = 1) }
            world.pass.run()
            world.catchUp.run()
            world.store.replace(ref(2), sms(2, body = "A made-up note on apples.", dateMs = MADE_UP_TIME + DAY))

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(MessagePlace.INBOX, world.rowOf(ref(2)).placement)
            assertNull(world.noteById(note).providerId)
            assertEquals(1, found("apples"))
        }

    @Test
    fun `a hidden row is compared by its whole content, also at the same date`() =
        runBlocking<Unit> {
            imported(1)
            world.addNote(sms(1)) { it.copy(binAt = 5, identicalCount = 1) }
            world.catchUp.run()
            assertEquals(MessagePlace.BIN, world.rowOf(ref(1)).placement)
            world.store.replace(ref(1), sms(1, body = "A made-up note on apples."))

            world.pass.run()

            assertEquals(MessagePlace.INBOX, world.rowOf(ref(1)).placement)
        }

    @Test
    fun `a part that cannot be read for now changes nothing`() =
        runBlocking<Unit> {
            val message = storedMms(id = 1, parts = listOf(filePart(0, "made-up-hash")))
            world.store.add(message)
            world.import.run()
            val note = world.addNote(message) { it.copy(starredAt = 5) }
            val print = world.rowOf(message.ref).exactPrint
            world.store.replace(message.ref, storedMms(id = 1, parts = listOf(filePart(0, null, byteLength = 0))))

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(print, world.rowOf(message.ref).exactPrint)
            assertEquals(1L, world.noteById(note).providerId)
        }

    @Test
    fun `a row that is not sorted yet is sorted`() =
        runBlocking<Unit> {
            imported(1)
            world.derived.useWriterConnection { connection ->
                connection.usePrepared("UPDATE message SET rule_category = NULL, category = NULL") { it.step() }
            }

            world.pass.run()

            assertNotNull(world.rowOf(ref(1)).category)
        }

    @Test
    fun `read state and box are copied without sorting again`() =
        runBlocking<Unit> {
            world.store.add(sms(1))
            world.store.add(sms(2, box = MessageBox.OUTBOX))
            world.import.run()
            val sorts = world.sorted
            world.store.replace(ref(1), sms(1, isRead = true))
            world.store.replace(ref(2), sms(2, box = MessageBox.SENT))

            world.pass.run()

            assertEquals(true, world.rowOf(ref(1)).isRead)
            assertEquals(MessageBox.SENT, world.rowOf(ref(2)).box)
            assertEquals(sorts, world.sorted)
        }

    @Test
    fun `a pass that finds nothing writes nothing`() =
        runBlocking<Unit> {
            imported(1, 2)
            world.addNote(sms(2)) { it.copy(binAt = 5, identicalCount = 1) }
            world.addNote(sms(8), providerId = null) { it.copy(starredAt = 5) }
            // Waits, as the only message equal to it has a note already.
            world.addNote(sms(2), providerId = null) { it.copy(starredAt = 6) }
            world.catchUp.run()
            world.pass.run()
            val sorts = world.sorted
            val before = world.driver.steps
            val writes = mutableListOf<String>()
            world.driver.onStep = { _, sql ->
                if (listOf("INSERT", "UPDATE", "DELETE", "REPLACE").any { sql.startsWith(it, true) }) writes += sql
            }

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals("from step $before", emptyList<String>(), writes)
            assertEquals(sorts, world.sorted)
        }

    @Test
    fun `an unmatched note is put back on its message after a clean pass`() =
        runBlocking<Unit> {
            imported(1, 2)
            val note = world.addNote(sms(2), providerId = null) { it.copy(binAt = 5, identicalCount = 1) }

            world.pass.run()

            assertEquals(2L, world.noteById(note).providerId)
            assertEquals(MessagePlace.BIN, world.rowOf(ref(2)).placement)
        }

    @Test
    fun `more unmatched notes than a page are all tried`() =
        runBlocking<Unit> {
            imported(1)
            repeat(500) { world.addNote(sms(100L + it), providerId = null) { note -> note.copy(starredAt = 5) } }
            val last = world.addNote(sms(1), providerId = null) { it.copy(starredAt = 5) }

            world.pass.run()

            assertEquals(1L, world.noteById(last).providerId)
        }

    @Test
    fun `while the import runs, only what it has passed and what is above its ids is written`() =
        runBlocking<Unit> {
            (1L..6L).forEach { world.store.add(sms(it)) }
            var pages = 0
            val import =
                FirstImport(world.store, world.databases, world.writer, world.phone, pageSize = 2)
            import.run { pages++ == 1 }
            assertEquals(listOf(5L, 6L), ids())
            world.store.remove(ref(5))
            world.store.add(sms(5, body = "A made-up late one.", dateMs = MADE_UP_TIME + DAY))
            world.store.add(sms(7, dateMs = MADE_UP_TIME))

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(listOf(5L, 6L, 7L), ids())
        }

    @Test
    fun `before the import has started it is left to it`() =
        runBlocking<Unit> {
            world.store.add(sms(1))

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(emptyList<Long>(), ids())
        }

    @Test
    fun `more rows gone than a page are all removed`() =
        runBlocking<Unit> {
            val ids = (1L..1_100L).toList()
            imported(*ids.toLongArray())
            ids.drop(1).forEach { world.store.remove(ref(it)) }

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(listOf(1L), ids())
        }

    private fun picture(
        vararg addresses: String,
        unread: Boolean = false,
    ) = storedMms(
        id = 4,
        parties =
            addresses.mapIndexed { at, address ->
                Party(if (at == 0) PartyRole.FROM else PartyRole.TO, address)
            },
        parts = listOfNotNull(textPart(0, "A made-up caption."), filePart(1, null).takeIf { unread }),
    )

    private suspend fun chatKeyOf(id: Long) = world.rows().single { it.providerId == id }.chatKey

    @Test
    fun `another sender of an ordinary message is written under its chat`() =
        runBlocking<Unit> {
            imported(1)
            val before = chatKeyOf(1)
            val old = sms(1)
            world.store.replace(old.ref, storedSms(1, phoneSender(9), old.body, old.dateMs))

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertNotEquals(before, chatKeyOf(1))
        }

    @Test
    fun `other participants of a picture message are written, also with a part that cannot be read`() =
        runBlocking<Unit> {
            listOf(false, true).forEach { unread ->
                world.reset()
                world.store.add(picture(phoneSender(1), unread = unread))
                world.import.run()
                world.store.replace(
                    picture(phoneSender(1)).ref,
                    picture(phoneSender(1), phoneSender(2), unread = unread),
                )

                assertEquals(PassEnd.CLEAN, world.pass.run())

                assertEquals("unread part $unread", true, "\n" in chatKeyOf(4))
                world.store.messagesRead = 0
                assertEquals(PassEnd.CLEAN, world.pass.run())
                // A row made while a part was unread is read by every pass, to take the part once it can be read.
                assertEquals("read again, unread part $unread", if (unread) 1 else 0, world.store.messagesRead)
            }
        }
}
