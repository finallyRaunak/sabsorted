// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.model.MessageBox
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.parser.Known
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SenderLookupTest {
    @get:Rule
    val world = SyncWorld()

    private var writtenReads = 0

    private fun countReads() {
        world.store.onCall = { if (it == "writtenTo") writtenReads++ }
    }

    private fun message(id: Long) = storedSms(id = id, body = "Made-up line $id.", dateMs = 1_000 + id)

    @Test
    fun `an import of 1,203 messages reads contacts and written-to numbers once`() =
        runBlocking<Unit> {
            (1L..1_203L).forEach { world.store.add(message(it)) }
            countReads()

            assertEquals(ImportEnd.FINISHED, world.import.run())

            assertEquals(1, writtenReads)
            assertEquals(1, world.phone.contactReads)
        }

    @Test
    fun `a page with nothing to sort reads neither`() =
        runBlocking<Unit> {
            world.arrive(message(1), message(2))
            world.phone.contactReads = 0
            countReads()

            world.write(message(1).ref, message(2).ref)

            assertEquals(0, writtenReads)
            assertEquals(0, world.phone.contactReads)
        }

    @Test
    fun `new messages share the written-to numbers and take contacts as they are`() =
        runBlocking<Unit> {
            countReads()
            world.arrive(message(1))
            world.phone.contacts = listOf(Contact(phoneSender(1), "Made-up Name"))

            world.arrive(message(2))

            assertEquals(1, writtenReads)
            assertEquals(Known.YES, world.facts.last().savedContact)
        }

    @Test
    fun `someone the person has just written to is known without reading again`() =
        runBlocking<Unit> {
            countReads()
            world.arrive(message(1))
            val to = phoneSender(9)
            world.arrive(storedSms(id = 2, address = to, box = MessageBox.SENT))

            world.arrive(storedSms(id = 3, address = to))

            assertEquals(1, writtenReads)
            assertEquals(Known.YES, world.facts.last().wroteTo)
        }

    @Test
    fun `both are read again after a contact changed and after an import ended`() =
        runBlocking<Unit> {
            countReads()
            world.arrive(message(1))
            world.derived.dao().markStale(emptyList())
            world.arrive(message(2))
            assertEquals(2, writtenReads)

            world.import.run()
            val before = writtenReads
            world.arrive(message(3))

            assertEquals(before + 1, writtenReads)
        }

    @Test
    fun `a read that fails is not kept`() =
        runBlocking<Unit> {
            world.store.onCall = { if (it == "writtenTo" && writtenReads++ == 0) world.store.failNext = 1 }

            world.arrive(message(1))
            world.arrive(message(2))

            assertEquals(Known.UNKNOWN, world.facts.first().wroteTo)
            assertEquals(Known.NO, world.facts.last().wroteTo)
        }
}
