// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

// What a pass asks of the store, and how far it gets when the store fails part of the way.

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.filePart
import com.itoolverse.sabsorted.data.fake.storedMms
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

private fun sms(
    id: Long,
    isRead: Boolean = false,
) = storedSms(id = id, body = "Made-up line $id.", dateMs = MADE_UP_TIME + id, isRead = isRead)

class PassCostTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun imported(count: Long) {
        (1..count).forEach { world.store.add(sms(it)) }
        world.import.run()
    }

    @Test
    fun `notes that only record a country make a pass read nothing whole`() =
        runBlocking<Unit> {
            imported(1_000)
            (1..1_000L).forEach { id -> world.addNote(sms(id)) { it.copy(country = "IN", decidedAt = null) } }
            world.catchUp.run()
            world.store.messagesRead = 0

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(0, world.store.messagesRead)
        }

    @Test
    fun `read state and removals are settled without reading a message whole`() =
        runBlocking<Unit> {
            imported(3)
            world.store.replace(ref(1), sms(1, isRead = true))
            world.store.remove(ref(2))
            world.store.messagesRead = 0

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(0, world.store.messagesRead)
            assertEquals(listOf(true, false), world.rows().sortedBy { it.providerId }.map { it.isRead })
        }

    @Test
    fun `picture messages of the parties their rows were made from are not read whole`() =
        runBlocking<Unit> {
            (1..3L).forEach { world.store.add(storedMms(id = it, dateMs = MADE_UP_TIME + it * 1_000)) }
            world.import.run()
            world.store.messagesRead = 0
            world.store.partiesRead = 0

            assertEquals(PassEnd.CLEAN, world.pass.run())

            assertEquals(0 to 3, world.store.messagesRead to world.store.partiesRead)
        }

    @Test
    fun `a pass without changes asks only for the recent picture messages`() =
        runBlocking<Unit> {
            val day = 86_400_000L
            (1..5L).forEach { world.store.add(storedMms(id = it, dateMs = MADE_UP_TIME + (it - 3) * 10 * day)) }
            world.phone.now = MADE_UP_TIME + day
            world.import.run()
            world.store.partiesRead = 0

            assertEquals(PassEnd.CLEAN, world.pass.run())

            // The one of yesterday and the two dated ahead.
            assertEquals(3, world.store.partiesRead)
        }

    @Test
    fun `only a row made while a part was unread is read whole, and once it can be read no more`() =
        runBlocking<Unit> {
            fun picture(
                id: Long,
                hash: String?,
            ) = storedMms(
                id = id,
                dateMs = MADE_UP_TIME + id * 1_000,
                parts = listOf(filePart(0, hash, byteLength = if (hash == null) 0 else 100)),
            )
            imported(3)
            (1..20L).forEach { world.arrive(picture(it, hash = "made-up-hash".takeIf { _ -> it != 7L })) }
            world.phone.now = MADE_UP_TIME + 30L * 24 * 60 * 60 * 1_000
            world.pass.run()
            world.store.messagesRead = 0

            assertEquals(PassEnd.CLEAN, world.pass.run())
            assertEquals(1, world.store.messagesRead)

            world.store.replace(picture(7, null).ref, picture(7, "made-up-hash"))
            world.pass.run()
            world.store.messagesRead = 0
            assertEquals(PassEnd.CLEAN, world.pass.run())
            assertEquals(0, world.store.messagesRead)
        }

    @Test
    fun `a part of the walk that fails does not stop the rest`() =
        runBlocking<Unit> {
            imported(2)
            val picture = storedMms(id = 1)
            world.arrive(picture)
            val waiting = world.addNote(sms(2), providerId = null) { it.copy(starredAt = 5) }
            world.store.add(sms(9))
            world.store.remove(picture.ref)
            var reads = 0
            // The first whole read is that of the new SMS.
            world.store.onCall = { if (it == "read" && ++reads == 1) world.store.failNext = 1 }

            assertEquals(PassEnd.FAILED, world.pass.run())

            assertEquals(listOf(1L, 2L), world.rows().map { it.providerId }.sorted())
            assertEquals(2L, world.noteById(waiting).providerId)
        }

    @Test
    fun `a kind that cannot be walked does not stop the other`() =
        runBlocking<Unit> {
            imported(1)
            val picture = storedMms(id = 1)
            world.arrive(picture)
            world.store.remove(picture.ref)
            var walks = 0
            world.store.onCall = { if (it == "stubs" && ++walks == 1) world.store.failNext = 1 }

            assertEquals(PassEnd.FAILED, world.pass.run())

            assertEquals(listOf(MessageKind.SMS), world.rows().map { it.kind })
        }

    @Test
    fun `a renamed contact makes the messages sent to them stale too`() =
        runBlocking<Unit> {
            world.phone.contacts = listOf(Contact(phoneSender(1), "Made-up Person"))
            world.store.add(storedSms(id = 1, box = MessageBox.SENT))
            world.store.add(storedSms(id = 2, address = phoneSender(2), box = MessageBox.SENT))
            world.import.run()
            world.contacts.run()
            world.write(ref(1), ref(2))
            val version = world.rowOf(ref(2)).ruleVersion
            world.phone.contacts = listOf(Contact(phoneSender(1), "Another Made-up"))

            world.contacts.run()

            assertEquals(listOf(0, version), listOf(1L, 2L).map { world.rowOf(ref(it)).ruleVersion })
        }

    @Test
    fun `contacts that could not be compared are compared at the next run`() =
        runBlocking<Unit> {
            imported(1)
            world.phone.contactReads = 0
            world.phone.contactFailures = 1
            assertEquals(PassEnd.FAILED, world.sync.onAppOpened())

            assertEquals(PassEnd.CLEAN, world.sync.onStoreChanged())

            assertEquals(2, world.phone.contactReads)
        }
}
