// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.sync

import com.itoolverse.sabsorted.data.fake.MADE_UP_TIME
import com.itoolverse.sabsorted.data.fake.storedSms
import com.itoolverse.sabsorted.data.identity.OwnNumbers
import com.itoolverse.sabsorted.data.model.MessageKind
import com.itoolverse.sabsorted.data.model.MessageRef
import com.itoolverse.sabsorted.data.repository.SearchFilter
import com.itoolverse.sabsorted.data.repository.StoredSearchRepository
import com.itoolverse.sabsorted.data.store.Contact
import com.itoolverse.sabsorted.parser.RULE_VERSION
import com.itoolverse.sabsorted.parser.fixtures.phoneSender
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private fun ref(id: Long) = MessageRef(MessageKind.SMS, id)

class ContactChangesTest {
    @get:Rule
    val world = SyncWorld()

    private suspend fun started() {
        world.store.add(storedSms(id = 1, address = phoneSender(1)))
        world.store.add(storedSms(id = 2, address = phoneSender(2)))
        world.import.run()
    }

    private suspend fun versions() = listOf(1L, 2L).map { world.rowOf(ref(it)).ruleVersion }

    private val saved = listOf(Contact(phoneSender(1), "Made-up Person"))

    @Test
    fun `a new, renamed or removed contact makes its messages stale`() =
        runBlocking<Unit> {
            started()
            val others = listOf(saved, listOf(Contact(phoneSender(1), "Another Made-up")), emptyList())
            others.forEachIndexed { index, contacts ->
                world.phone.contacts = contacts
                val marks = world.derived.dao().staleMarks()

                world.contacts.run()

                assertEquals("change $index", listOf(0, RULE_VERSION), versions())
                assertEquals("change $index", marks + 1, world.derived.dao().staleMarks())
                world.writer.write(world.stored(ref(1)), Origin.REBUILD)
            }
        }

    @Test
    fun `a contact without messages still counts the change`() =
        runBlocking<Unit> {
            started()
            world.phone.contacts = listOf(Contact(phoneSender(9), "Made-up Person"))

            world.contacts.run()

            assertEquals(1L, world.derived.dao().staleMarks())
        }

    @Test
    fun `unchanged or unreadable contacts change nothing`() =
        runBlocking<Unit> {
            started()
            world.phone.contacts = saved
            world.contacts.run()
            val marks = world.derived.dao().staleMarks()

            world.contacts.run()
            world.phone.contacts = null
            world.contacts.run()

            assertEquals(marks, world.derived.dao().staleMarks())
            assertEquals(
                1,
                world.derived
                    .dao()
                    .knownContacts()
                    .size,
            )
        }

    private suspend fun named() =
        StoredSearchRepository(world.databases, world.store, world.phone) { OwnNumbers() }
            .search("Made-up Person", SearchFilter(), null, 10)
            .messages
            .map { it.handle.ref.id }

    // One message read in with its contact's name, one that arrives while contacts cannot be read.
    private suspend fun arrivedWithoutContacts() {
        world.phone.contacts = saved
        world.contacts.run()
        world.store.add(storedSms(id = 1, address = phoneSender(1)))
        world.import.run()
        world.phone.contacts = null
        world.restart()
        world.store.add(storedSms(id = 2, address = phoneSender(1), dateMs = MADE_UP_TIME + 1_000))
        world.startup.run()
    }

    @Test
    fun `a name missed while contacts could not be read is found once they can, though nothing changed`() =
        runBlocking<Unit> {
            arrivedWithoutContacts()
            assertEquals(listOf(1L), named())

            world.phone.contacts = saved
            world.restart()
            world.startup.run()

            assertEquals(listOf(2L, 1L), named())
            // Done once: a later start finds nothing to sort again.
            val marks = world.derived.dao().staleMarks()
            val sorted = world.sorted
            world.restart()
            world.startup.run()
            assertEquals(marks to sorted, world.derived.dao().staleMarks() to world.sorted)
        }

    @Test
    fun `while contacts stay unreadable nothing is sorted again`() =
        runBlocking<Unit> {
            arrivedWithoutContacts()
            val marks = world.derived.dao().staleMarks()
            val sorted = world.sorted

            repeat(2) {
                world.restart()
                world.startup.run()
            }

            assertEquals(marks to sorted, world.derived.dao().staleMarks() to world.sorted)
        }

    @Test
    fun `a death after the rows are marked still ends with the name`() =
        runBlocking<Unit> {
            arrivedWithoutContacts()
            world.phone.contacts = saved
            // Marked and not yet sorted again.
            world.contacts.run()
            world.restart()

            world.startup.run()

            assertEquals(listOf(2L, 1L), named())
        }
}
